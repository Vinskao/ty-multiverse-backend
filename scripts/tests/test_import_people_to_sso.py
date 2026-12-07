import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import import_people_to_sso as sso


def row(name, email=None, **extra):
    return {"name": name, "email": email, **extra}


class PlanTest(unittest.TestCase):
    def test_creates_user_named_after_lowercased_name(self):
        plan = sso.plan([row("Wavo")], existing=set())
        self.assertEqual([u["username"] for u in plan.create], ["wavo"])

    def test_email_is_optional(self):
        plan = sso.plan([row("Wavo"), row("Xica", "x@example.com"), row("Blank", "  ")], existing=set())
        by = {u["username"]: u for u in plan.create}
        self.assertNotIn("email", by["wavo"])
        self.assertEqual(by["xica"]["email"], "x@example.com")
        self.assertNotIn("email", by["blank"])

    def test_invalid_email_is_dropped_not_fatal(self):
        plan = sso.plan([row("Wavo", "not-an-email")], existing=set())
        self.assertEqual(len(plan.create), 1)
        self.assertNotIn("email", plan.create[0])
        self.assertTrue(any("email" in w for w in plan.warnings))

    def test_new_users_have_no_password_and_must_set_one_with_totp(self):
        user = sso.plan([row("Wavo")], existing=set()).create[0]
        self.assertTrue(user["enabled"])
        self.assertNotIn("credentials", user)
        self.assertEqual(set(user["requiredActions"]), {"UPDATE_PASSWORD", "CONFIGURE_TOTP"})
        self.assertFalse(user["emailVerified"])

    def test_skips_existing_users_case_insensitively(self):
        plan = sso.plan([row("Wavo")], existing={"WAVO"})
        self.assertEqual(plan.create, [])
        self.assertEqual(plan.skipped_existing, ["wavo"])

    def test_skips_blank_names(self):
        plan = sso.plan([row(""), row(None), row("  ")], existing=set())
        self.assertEqual(plan.create, [])
        self.assertEqual(len(plan.skipped_invalid), 3)

    def test_collision_after_lowercasing_creates_only_first_and_reports_rest(self):
        plan = sso.plan([row("Wavo"), row("WAVO")], existing=set())
        self.assertEqual(len(plan.create), 1)
        self.assertEqual(len(plan.skipped_invalid), 1)

    def test_rejects_names_with_characters_keycloak_would_mangle(self):
        plan = sso.plan([row("a b"), row("a/b"), row("a@b")], existing=set())
        self.assertEqual(plan.create, [])
        self.assertEqual(len(plan.skipped_invalid), 3)

    def test_keeps_non_ascii_names(self):
        plan = sso.plan([row("千秋")], existing=set())
        self.assertEqual(plan.create[0]["username"], "千秋")

    def test_never_grants_roles_or_groups(self):
        user = sso.plan([row("Wavo")], existing=set()).create[0]
        for key in ("realmRoles", "groups", "clientRoles", "attributes"):
            self.assertNotIn(key, user)

    def test_same_email_twice_keeps_it_on_first_user_only(self):
        plan = sso.plan([row("A", "x@example.com"), row("B", "x@example.com")], existing=set())
        by = {u["username"]: u for u in plan.create}
        self.assertEqual(by["a"]["email"], "x@example.com")
        self.assertNotIn("email", by["b"])
        self.assertTrue(any("duplicate" in w for w in plan.warnings))


class ExistingEmailTest(unittest.TestCase):
    def test_skips_a_person_whose_email_already_belongs_to_an_account(self):
        plan = sso.plan([row("Wavo", "W@example.com"), row("Xica")], existing={"someone"},
                        existing_emails={"w@example.com": "someone"})
        self.assertEqual([u["username"] for u in plan.create], ["xica"])
        self.assertEqual(plan.skipped_email, ["wavo: email already used by account someone"])


class SessionTest(unittest.TestCase):
    def test_logs_in_once_and_refreshes_before_the_token_expires(self):
        now, calls = [0.0], []

        def post(form):
            calls.append(form["grant_type"])
            return {"access_token": f"t{len(calls)}", "refresh_token": "r", "expires_in": 60}

        token = sso.Session(post, "wavo", "pw", "123456", clock=lambda: now[0])
        self.assertEqual((token(), token()), ("t1", "t1"))
        now[0] = 50
        self.assertEqual(token(), "t2")
        self.assertEqual(calls, ["password", "refresh_token"])


class TemplateRolesTest(unittest.TestCase):
    def test_drops_realm_default_roles(self):
        roles = [{"name": "default-roles-peoplesystem"}, {"name": "offline_access"},
                 {"name": "uma_authorization"}, {"name": "palais-member"}]
        t = sso.template_roles(roles)
        self.assertEqual([r["name"] for r in t.roles], ["palais-member"])

    def test_flags_privileged_roles(self):
        t = sso.template_roles([{"name": "manage-users"}, {"name": "realm-admin"}, {"name": "palais-checker"}])
        self.assertEqual(sorted(t.privileged), ["manage-users", "realm-admin"])

    def test_plain_roles_are_not_privileged(self):
        t = sso.template_roles([{"name": "palais-member"}])
        self.assertEqual(t.privileged, [])

    def test_check_refuses_privileged_unless_allowed(self):
        t = sso.template_roles([{"name": "manage-users"}])
        with self.assertRaises(SystemExit):
            sso.check_template(t, allow_privileged=False)
        sso.check_template(t, allow_privileged=True)


if __name__ == "__main__":
    unittest.main()
