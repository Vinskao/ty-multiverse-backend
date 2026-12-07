#!/usr/bin/env python3
"""Batch-create Keycloak (SSO) users for every person in the people table.

Dry-run by default: prints the plan and changes nothing. Pass --apply to create users.

  python scripts/import_people_to_sso.py --people-json people.json            # preview
  KEYCLOAK_ADMIN_TOKEN=... python scripts/import_people_to_sso.py \
      --people-json people.json --keycloak-url https://HOST/sso --realm PeopleSystem --apply

people.json is the list returned by the backend (POST /people/get-all, field "data") or any list of
objects with "name" and optional "email". Username = lowercased name. New users get no password and no
roles: they must set a password and TOTP at first login. Keep the admin token out of Git and shell history.
"""
import argparse
import getpass
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass, field

REQUIRED_ACTIONS = ["UPDATE_PASSWORD", "CONFIGURE_TOTP"]
BAD_USERNAME = re.compile(r"[\s/\@<>:\"'?#%]")
EMAIL = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")


DEFAULT_ROLE = re.compile(r"^(default-roles-.*|offline_access|uma_authorization)$")
PRIVILEGED_ROLE = re.compile(r"(admin|manage|impersonat|create-client|query-)", re.I)


@dataclass
class Template:
    roles: list = field(default_factory=list)
    groups: list = field(default_factory=list)
    privileged: list = field(default_factory=list)


def template_roles(roles, groups=()):
    """Roles/groups copied from the template account; realm defaults are dropped, privileged ones flagged."""
    kept = [r for r in roles if not DEFAULT_ROLE.match(r["name"])]
    return Template(kept, list(groups), [r["name"] for r in kept if PRIVILEGED_ROLE.search(r["name"])])


def check_template(t, allow_privileged):
    if t.privileged and not allow_privileged:
        sys.exit(f"template account holds privileged roles {t.privileged}; refusing to hand them to every user "
                 "with an email. Pass --allow-privileged only if that is really intended.")


@dataclass
class Plan:
    create: list = field(default_factory=list)
    skipped_existing: list = field(default_factory=list)
    skipped_invalid: list = field(default_factory=list)
    skipped_email: list = field(default_factory=list)
    warnings: list = field(default_factory=list)


def plan(rows, existing, existing_emails=None):
    """existing_emails: {lowercased email: username} of current accounts; such a person is not given a second one."""
    existing_emails = existing_emails or {}
    result = Plan()
    taken = {e.lower() for e in existing}
    seen_emails = set()
    for r in rows:
        name = (r.get("name") or "").strip()
        if not name:
            result.skipped_invalid.append(f"{r.get('name')!r}: empty name")
            continue
        if BAD_USERNAME.search(name):
            result.skipped_invalid.append(f"{name!r}: characters not allowed in a username")
            continue
        username = name.lower()
        if username in taken:
            if username in {e.lower() for e in existing}:
                result.skipped_existing.append(username)
            else:
                result.skipped_invalid.append(f"{name!r}: collides with another person's username")
            continue
        owner = existing_emails.get((r.get("email") or "").strip().lower())
        if owner:
            result.skipped_email.append(f"{username}: email already used by account {owner}")
            continue
        user = {"username": username, "enabled": True, "emailVerified": False,
                "requiredActions": list(REQUIRED_ACTIONS)}
        email = (r.get("email") or "").strip()
        if email:
            if not EMAIL.match(email):
                result.warnings.append(f"{username}: invalid email {email!r} dropped")
            elif email.lower() in seen_emails:
                result.warnings.append(f"{username}: duplicate email {email!r} dropped")
            else:
                seen_emails.add(email.lower())
                user["email"] = email
        taken.add(username)
        result.create.append(user)
    return result


class Session:
    """A token that renews itself: admin access tokens often last 60 seconds, shorter than a batch import."""

    def __init__(self, post, username, password, totp, clock=time.monotonic):
        self._post, self._clock = post, clock
        self._take({"grant_type": "password", "username": username, "password": password,
                    **({"totp": totp} if totp else {})})

    def _take(self, form):
        reply = self._post({"client_id": "admin-cli", **form})
        self._access, self._refresh = reply["access_token"], reply["refresh_token"]
        self._renew_at = self._clock() + reply["expires_in"] * 0.7

    def __call__(self):
        if self._clock() >= self._renew_at:
            self._take({"grant_type": "refresh_token", "refresh_token": self._refresh})
        return self._access


def _token_endpoint(base):
    def post(form):
        req = urllib.request.Request(f"{base}/realms/master/protocol/openid-connect/token", method="POST",
                                     data=urllib.parse.urlencode(form).encode())
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return json.loads(resp.read())
        except urllib.error.HTTPError as e:
            sys.exit(f"login failed: HTTP {e.code} {e.read()[:200]!r}")
    return post


def _bearer(token):
    return f"Bearer {token() if callable(token) else token}"


def _request(url, token, method="GET", body=None):
    req = urllib.request.Request(url, method=method, data=None if body is None else json.dumps(body).encode(),
                                 headers={"Authorization": _bearer(token), "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        return resp.status, resp.read()


def existing_users(base, realm, token):
    """(usernames, {email: username}) of every account in the realm."""
    names, emails, first = set(), {}, 0
    while True:
        _, raw = _request(f"{base}/admin/realms/{realm}/users?first={first}&max=200&briefRepresentation=true", token)
        page = json.loads(raw)
        names.update(u["username"] for u in page)
        emails.update({u["email"].lower(): u["username"] for u in page if u.get("email")})
        if len(page) < 200:
            return names, emails
        first += 200


def fetch_template(base, realm, token, username):
    _, raw = _request(f"{base}/admin/realms/{realm}/users?username={urllib.parse.quote(username)}&exact=true", token)
    found = json.loads(raw)
    if not found:
        sys.exit(f"template user {username!r} not found in realm {realm}")
    uid = found[0]["id"]
    _, roles = _request(f"{base}/admin/realms/{realm}/users/{uid}/role-mappings/realm", token)
    _, groups = _request(f"{base}/admin/realms/{realm}/users/{uid}/groups", token)
    return template_roles(json.loads(roles), json.loads(groups))


def grant(base, realm, token, user_id, t):
    if t.roles:
        _request(f"{base}/admin/realms/{realm}/users/{user_id}/role-mappings/realm", token, "POST", t.roles)
    for g in t.groups:
        _request(f"{base}/admin/realms/{realm}/users/{user_id}/groups/{g['id']}", token, "PUT")


def load_people(path):
    data = json.load(open(path, encoding="utf-8"))
    return data["data"] if isinstance(data, dict) else data


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--people-json", required=True)
    ap.add_argument("--keycloak-url", help="e.g. https://HOST/sso (needed to skip existing users and for --apply)")
    ap.add_argument("--realm", default="PeopleSystem")
    ap.add_argument("--email-role-from", metavar="USERNAME",
                    help="copy this existing user's realm roles and groups to new users that have an email "
                         "(everyone else gets no roles)")
    ap.add_argument("--allow-privileged", action="store_true",
                    help="allow copying admin/manage-style roles from the template user")
    ap.add_argument("--apply", action="store_true", help="really create the users (default: preview only)")
    ap.add_argument("--login", metavar="ADMIN",
                    help="log in as this master-realm admin (asks for password and TOTP) instead of using the token variable")
    args = ap.parse_args(argv)

    token = os.environ.get("KEYCLOAK_ADMIN_TOKEN", "")
    existing, existing_emails = set(), {}
    if args.login:
        if not args.keycloak_url:
            sys.exit("--login needs --keycloak-url")
        token = Session(_token_endpoint(args.keycloak_url.rstrip("/")), args.login,
                        getpass.getpass("Keycloak password: "), input("TOTP code: ").strip())
    if args.keycloak_url:
        if not token:
            sys.exit("KEYCLOAK_ADMIN_TOKEN is required when --keycloak-url is given")
        existing, existing_emails = existing_users(args.keycloak_url.rstrip("/"), args.realm, token)
    elif args.apply:
        sys.exit("--apply needs --keycloak-url and KEYCLOAK_ADMIN_TOKEN")

    template = None
    if args.email_role_from:
        if not args.keycloak_url:
            sys.exit("--email-role-from needs --keycloak-url")
        template = fetch_template(args.keycloak_url.rstrip("/"), args.realm, token, args.email_role_from)
        check_template(template, args.allow_privileged)
        print(f"template {args.email_role_from}: roles={[r['name'] for r in template.roles]} "
              f"groups={[g.get('path', g.get('name')) for g in template.groups]}")

    p = plan(load_people(args.people_json), existing, existing_emails)
    with_email = [u["username"] for u in p.create if "email" in u]
    print(f"to create: {len(p.create)} (with email: {len(with_email)})  "
          f"already exist: {len(p.skipped_existing)}  email taken: {len(p.skipped_email)}  skipped: {len(p.skipped_invalid)}")
    for label, items in (("email taken", p.skipped_email), ("skipped", p.skipped_invalid), ("warning", p.warnings)):
        for item in items:
            print(f"  {label}: {item}")
    for u in p.create:
        print(f"  + {u['username']}" + (f"  <{u['email']}>" if "email" in u else ""))
    if not args.apply:
        print("preview only; nothing was created. Re-run with --apply to create.")
        return 0
    if args.login and input(f"Type yes to create {len(p.create)} users: ").strip() != "yes":
        print("cancelled; nothing was created.")
        return 0

    base = args.keycloak_url.rstrip("/")
    failed = 0
    for u in p.create:
        try:
            realm = urllib.parse.quote(args.realm)
            req = urllib.request.Request(f"{base}/admin/realms/{realm}/users", method="POST",
                                         data=json.dumps(u).encode(),
                                         headers={"Authorization": _bearer(token),
                                                  "Content-Type": "application/json"})
            with urllib.request.urlopen(req, timeout=30) as resp:
                user_id = resp.headers["Location"].rsplit("/", 1)[-1]
            if template and "email" in u:
                grant(base, realm, token, user_id, template)
        except urllib.error.HTTPError as e:
            failed += 1
            print(f"  FAILED {u['username']}: HTTP {e.code} {e.read()[:200]!r}")
    print(f"created {len(p.create) - failed}, failed {failed}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
