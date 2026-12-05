# 人物關係與人物檔案面板

點 Palais 的角色會開「人物檔案面板」：基本資料，加上這個人和資料庫裡**所有其他人**的關係（頭像、名字、一句話、依好感度上色）。目前從 `palais/group` 開始，面板是共用元件，其他頁面也能用。

```mermaid
flowchart LR
    C["點角色"] --> P["人物檔案面板"]
    P --> A["GET /people/relationships/名字"]
    A --> R["RelationshipResolver 合併"]
    R --> T["people_relationship 手動關係"]
    R --> D["people 部門 軍團 陣營"]
```

## 資料模型

試算表（`memberMain`）只有每個人各自的欄位，沒有「兩人之間」的資料，所以新增分頁 **`relationship`** 與資料表 `people_relationship`（`db/people_relationship.sql`），記**有方向**的「A 眼中的 B」。一列是這一對人的**起始定位**：

| 欄位 | 說明 |
| --- | --- |
| `person`、`other` | 兩個人的 `name`（必須存在於 `people`、不能相同） |
| `kind` | 小寫英文／連字號：friend、rival、lover、family、mentor… |
| `label`、`labelEn` | 一句話定位（中文必填、英文可空，各 ≤ 80 字） |
| `lust` 慾望、`love` 愛、`friendship` 友誼 | 各 **0–100**，基礎 **0** |

A→B 和 B→A 可以不同。三個值之後由**兩人以上的集體事件**拉高（事件種類還沒決定，**尚未實作**；只有起始值能從試算表同步）。

沒有列的組合不必存，後端合併時依序決定（`RelationshipResolver`）：

1. 自己填的（`manual`）
2. 只有對方填過的（`manual-reverse`）
3. 同部門 → 同軍團 → 同陣營（`derived`，三個值都是 0）
4. 都沒有 → `none`（面板預設隱藏，按「顯示全部」才出現；三個值 0）

排序：有填的先，依三值總和由大到小；再來是推導的（部門 > 軍團 > 陣營）；最後是沒往來的。已刪除的人不會出現。

### 數值設計（參考遊戲 MallowfallLust 0.6.0）

只讀它的數值結構，沒有取用內容或素材：

- 每個角色對另一個人有好感、慾望、愛、反感四個值，各自**夾在 0 ~ 上限**，加減都用 `max(0, min(MAX, 舊 + n))`。我們沿用這個夾法，三個值上限 100。
- 每個角色有自己的**起始值**（遊戲的 `STAT_START`），對應我們試算表的一列。
- 門檻把數字翻成一句話：好感 ≥15「相處中」、≥35「好朋友」、≥60「很親近」；慾望或愛 ≥40 才算「心動」。面板用同樣的門檻上色。
- 遊戲另有「反感」（隨天數遞減）。你只要三個值，所以**沒有做**；之後要加是新增一欄的事。

## API

| 方法 | 路徑 | 權限 |
| --- | --- | --- |
| GET | `/people/relationships/{name}` | 公開（與 people 讀取一致）；查無此人 404 |
| PUT | `/people/relationships` | `manage-users`；一列 |
| POST | `/people/relationships/sync[?prune=true]` | `manage-users`（JWT；**不收內部令牌**）；整批 |
| DELETE | `/people/relationships?person=&other=` | `manage-users`；沒有這列 404 |

`sync`：先驗證每一列，**任何一列不合法就整批不寫**，回 400 與 `data.problems`（`row N: …`，N 與試算表資料列一致，從 1 開始）。`prune=true` 才會刪除資料表裡不在這批的列（試算表成為唯一來源）；空清單搭配 `prune` 一律拒絕，避免誤清空。

## 試算表 → 資料庫同步（Apps Script）

在 PeopleSystem 試算表的 Apps Script 加入下面的函式（`getKeycloakToken()` 沿用 `ty-multiverse-frontend/docs/SECURITY_AND_AUTH_GUIDE.md` 的版本；腳本屬性加 `BACKEND_URL`，例如 `https://<站台>/tymb`——後端自己驗 JWT，不必經 Gateway）。先不加 `prune` 試跑，確認列號與錯誤訊息再開。

```javascript
function syncRelationships(prune) {
  const sheet = SpreadsheetApp.getActive().getSheetByName('relationship');
  const [head, ...rows] = sheet.getDataRange().getValues();
  const col = n => head.indexOf(n);
  const num = v => (v === '' || v === null ? 0 : Number(v));
  const body = rows.filter(r => r[col('person')] !== '').map(r => ({
    person: String(r[col('person')]).trim(), other: String(r[col('other')]).trim(),
    kind: String(r[col('kind')]).trim(), label: String(r[col('label')]).trim(),
    labelEn: String(r[col('labelEn')] || '').trim() || null,
    lust: num(r[col('lust')]), love: num(r[col('love')]), friendship: num(r[col('friendship')]),
  }));
  const url = PropertiesService.getScriptProperties().getProperty('BACKEND_URL')
    + '/people/relationships/sync' + (prune ? '?prune=true' : '');
  const res = UrlFetchApp.fetch(url, {
    method: 'post', contentType: 'application/json', payload: JSON.stringify(body),
    headers: { Authorization: 'Bearer ' + getKeycloakToken() }, muteHttpExceptions: true,
  });
  Logger.log(res.getResponseCode() + ' ' + res.getContentText());
}
```

注意：`rows` 篩掉了 `person` 為空的列，所以錯誤訊息的 `row N` 是「有資料的第 N 列」；中間有空白列時，與試算表列號會差幾列。

## 開發方法

1. 後端測試：`./mvnw test`（解析規則 `RelationshipResolverTest`、驗證與整批同步 `PeopleRelationshipServiceTest`、端點 `PeopleRelationshipControllerWebTest`、授權矩陣 `SecurityRulesWebTest`）。
2. 前端測試（見 skill `node-windows`）：`node node_modules/vitest/vitest.mjs run tests/palais`。邏輯在 `src/scripts/palais/relationships.ts`，DOM 在 `profilePanel.ts`，樣式 `src/styles/profile-panel.css`。
3. **上線順序：先套 `db/people_relationship.sql`，再部署後端。** 資料表不存在時 GET 會失敗，面板只會顯示「無法載入關係」和重試鈕，基本資料與 group 頁不受影響。表由 SQL 檔建立，不靠 Hibernate 的 `hbm2ddl`（`PeopleRelationship` 刻意不是 JPA entity）。舊版（只有 `affinity`）建過表也能重複執行同一個檔案升級。
4. 填資料：在試算表 `relationship` 分頁填，執行 `syncRelationships()`。目前沒有編輯畫面。
5. 在別的頁面使用面板：`openProfilePanel({ person, people, apiBase, imageBase, onViewImage })`。新增文字請同時補英文（`copy` 表是 `[英, 中]`）。

## 批次建立 SSO 帳號

`scripts/import_people_to_sso.py`（測試 `scripts/tests/test_import_people_to_sso.py`）。**預設只預演**，加 `--apply` 才會建立。

- 登入名稱 = `name` 轉小寫；沒有 email 也能建；重名、含空白或特殊字元的會列為略過。
- 新帳號沒有密碼、沒有角色，首次登入強制設定密碼與 TOTP。
- `--email-role-from <帳號>`：有 email 的人複製該帳號的 realm 角色與群組（其他人仍無角色）。若該帳號帶 admin／manage 類角色，預設拒絕，需 `--allow-privileged`。
- 管理員權杖只從環境變數 `KEYCLOAK_ADMIN_TOKEN` 讀，不進 Git。

```bash
python scripts/import_people_to_sso.py --people-json people.json \
  --keycloak-url https://<host>/sso --email-role-from sorane          # 預演
```
