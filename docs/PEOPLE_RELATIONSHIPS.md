# 人物關係與人物檔案面板

登入 Palais Group 後點角色，即可看到圖片、基本資料和人物關係。先按四項分數總和顯示前 6 人，按「載入更多」每次顯示 10 人。使用者可以逐步查看所有其他人。

```mermaid
flowchart LR
    Sheet[relationship 分頁] --> Sync[同步固定關係]
    Sync --> Labels[固定類型及標籤]
    Admin[具 manage-users 權限的呼叫端] --> Inc[增加有方向的分數]
    Inc --> Scores[PostgreSQL 分數表]
    Labels --> Read[讀取人物關係]
    Scores --> Read
    People[人物及組織資料] --> Read
    Read --> Panel[角色面板先顯示 6 人再每次增加 10 人]
```

## 資料模型

- `people_relationship` 保存固定的 `person`、`other`、`kind`、`label`、`labelEn`。沒有直接標籤時，依反向標籤、同部門、同軍團、同陣營、尚無往來的順序補上。
- `people_relationship_score` 保存 `love`、`lust`、`friendship`、`hatred`。每項為 0–100，所有未計分的組合讀取為 0。A→B 和 B→A 各自累計。首次增加才會建立分數列。
- 面板排序先比較四項分數總和，平手時沿用後端的固定關係優先序和名稱順序。

## API

| 方法 | 路徑 | 權限 |
| --- | --- | --- |
| GET | `/people/relationships/{name}` | 公開，查無此人回 404 |
| POST | `/people/relationships/scores/increment` | Keycloak JWT，需 `manage-users` |
| PUT | `/people/relationships` | `manage-users`，寫入固定關係 |
| POST | `/people/relationships/sync[?prune=true]` | `manage-users`，整批同步固定關係 |
| DELETE | `/people/relationships?person=&other=` | `manage-users`，刪除固定關係 |

增加分數的請求範例，站台請使用 `/tymb` 前綴。

```json
{"person":"A","other":"B","love":8,"hatred":3}
```

輸入的是要加的分數，未填欄位視為 0。每次增量為 0–100 的整數，至少有一項大於 0。API 回傳增加後的四項分數，每項最多 100。同一對角色的併發請求由 PostgreSQL 原子累加。重送成功的請求會再次加分。

## 試算表同步

PeopleSystem 的 `relationship` 分頁繼續供應固定關係。Apps Script 保留既有的 `getKeycloakToken()`、`BACKEND_URL` 和同步路徑。送出資料時，`person` 與 `other` 用既有名字，`kind` 用小寫英文與連字號，`label` 為 1–80 字，`labelEn` 可空。舊版同步仍可提交三個分數欄位，後端會接受範圍合法的舊欄位，實際同步只寫固定關係。任何一列不合法都回 400 和 `data.problems`，整批不寫。第一次同步省略 `prune`。`prune=true` 只清理固定關係列，空清單搭配 prune 會拒絕。

## 開發方法

1. 先用前端測試重現舊面板的圖片按鈕、分頁和四項數值缺口，並驗證關閉會取消該面板的請求。使用原生 modal，讓關閉按鈕、Esc 和點外側都能關閉同一層。
2. 固定關係與即時分數分表，保留既有三個舊欄位供相容，新的讀取一律以分數表為準。先加 API 權限測試，再以單一 SQL upsert 增加分數。
3. 既有環境先套 `db/people_relationship_score.sql` 再部署後端。全新環境依序套 `db/people_relationship.sql` 與 `db/people_relationship_score.sql`。兩份可重複執行。
4. 測試指令：`mvn -B -Dtest=PeopleRelationshipControllerWebTest,PeopleRelationshipServiceTest,RelationshipResolverTest,SecurityRulesWebTest test`。前端使用 `node node_modules/vitest/vitest.mjs run tests/palais tests/lang/literalCoverage.test.ts`。

## 一次性軍團友誼初始化

2026-12-06 先從 PeopleSystem 的 `armyMain` 核對 `memberMain` 軍團 ID，再同步修正的欄位。手動執行 `db/people_relationship_seed_army_friendship.sql`，將同派系、同軍團 ID 且軍團名稱一致的不同角色，各方向的未建立分數初始化為友誼 50。其他分數沿用 0，既有分數列保留。使用 `psql -1 -v ON_ERROR_STOP=1 -f` 在單一交易內執行，確認首次結果與預估配對數相符。重跑時由 `people_relationship_seed_run` 的唯一紀錄略過初始化。後續新增成員沿用正常初值。

軍團欄位修正應依人名比對後就地更新。舊版 Apps Script 整表同步會執行 `delete-all`，而關係表的外鍵會在刪除人物時連帶刪除固定關係和動態分數。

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

## 人物姓名欄位

| 欄位 | 內容 |
|---|---|
| `firstName`／`lastName` | 原文的名與姓，中文模式顯示（中日文姓在前），也用來建立登入帳號 |
| `codeFirstName`／`codeLastName` | 羅馬字的名與姓，英文模式顯示；空白時退回原文 |
| `title` | 稱號。`the …`、`from …` 接在名字後，其他放前面 |

舊欄位 `nameOriginal`、`codeName` 已於 2026-12-07 移除（`db/people_code_name_parts.sql`）。顯示規則在前端 `src/scripts/palais/personName.ts`。

## Sheet 同步路徑與權限（2026-12-07）

```mermaid
flowchart LR
  S["Apps Script · syncPeople / syncWeapons"] -->|"client people-sheet-sync"| G["Gateway · People DTO"]
  G --> B["Backend · insert-multiple"]
  B -->|"RabbitMQ（時間是陣列）"| C["Rust consumer"]
  C --> D["people / weapon"]
```

- 同步帳號只准 `POST /people/insert-multiple` 與 `/weapons/insert-multiple`，沒有 `manage-users`（`SecurityConfig`，測試 `SecurityRulesWebTest`）。
- **新增人物欄位時，Gateway 的 `dto/People.java` 也要加。** Gateway 缺欄位會默默丟掉，批次 upsert 再把資料庫該欄清空（`firstName`／`lastName` 發生過）。同步後要查資料庫的值，HTTP 200 不代表欄位有寫入。
- Backend 發到 RabbitMQ 的 `LocalDateTime` 是 Jackson 陣列，consumer 必須讀得懂。
