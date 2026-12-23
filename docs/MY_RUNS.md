# 每個人自己的活力（/my-runs）

## 做什麼、何時觸發
登入的使用者在網站 `/run` 上傳 TCX 檔，後端存下從起點到終點的完整路線與距離、時間、爬升，頁面畫成 3D 地圖。預設只有本人看得到，按「公開」的那一筆才有公開網址。

## 架構圖
```mermaid
flowchart TD
    M[會員在 /vitality 選 TCX 檔] -->|登入憑證| P[前端 /api/my-runs]
    F[創辦人在 /run 選 TCX 檔] -->|登入憑證| P
    P --> C{MyRunsController<br/>FounderIdentity：是創辦人嗎}
    S[創辦人手機捷徑<br/>X-Health-Token] --> T
    C -->|是| T[TcxUpload]
    T --> H[(health_workout<br/>health_run_route<br/>首頁的創辦人紀錄)]
    C -->|不是| V[檢查速度是否合理]
    V --> U[(member_run<br/>以登入帳號編號分開)]
    U -->|本人| R[GET /my-runs]
    U -->|本人| S[GET /my-runs/stats<br/>MemberStats 計算]
    H -->|創辦人| R
    I[會員的 iPhone 捷徑<br/>X-Upload-Key] --> A[前端 /api/my-runs]
    A --> K{金鑰的雜湊屬於哪位會員}
    K -->|找到| V
    K -->|找不到| X[401，不讀檔案]
    U -->|按了公開，去掉心率| O[GET /health-data/routes/編號]
    H --> O
```

## 身分怎麼核對
- 會員是誰只看驗證過的登入憑證裡的帳號編號（Keycloak `sub`），請求裡沒有任何欄位可以指定別人。每一句 SQL 都帶這個編號。
- 創辦人的手機捷徑只有一把金鑰，寫進創辦人的紀錄。網站上「有 `manage-users` 角色」的帳號就是創辦人，`/my-runs` 直接讀寫同一份紀錄，所以手機和網頁傳的是同一份，重複的檔案更新同一筆。
- 之後若有第二個帳號拿到 `manage-users`，把創辦人的帳號編號設成 `HEALTH_OWNER_SUBJECT`（Secret `health-data-credentials`），就只認那一個。
- 創辦人的路線本來就全部公開，所以沒有公開開關；刪除仍走 `DELETE /health-data/routes/{id}`。

## 隱私由使用者決定
不自動裁切、不改動使用者的紀錄。會員的紀錄預設不公開；公開前頁面寫明起點和終點也看得到。創辦人的紀錄一律公開，所以要藏的地方設隱私圈（`HEALTH_ROUTE_PRIVATE_ZONES`）或換地方按開始。

## 端點（全部要登入）
| 端點 | 說明 |
|---|---|
| `GET /my-runs` | `{founder, runs, others}`；`others` 是沒有路線的運動 |
| `GET /my-runs/stats` | 本人的指標，格式和 `/health-data/summary` 相同；創辦人回 `{founder: true}`，改讀公開摘要 |
| `GET /my-runs/{id}` | 一筆的路線（含心率） |
| `POST /my-runs` | 本文是 TCX 原檔，30 MiB 內。400 檔案或速度不對、409 滿 200 筆、422 不到 100 公尺也不到 5 分鐘、429 一小時超過 30 次 |
| `PUT /my-runs/{id}/sharing` | `{"shared": true}` |
| `DELETE /my-runs/{id}`、`DELETE /my-runs` | 刪一筆、全部刪除 |

| `POST /my-runs/phone-key` | 產生手機捷徑用的上傳金鑰，只在這次回應出現；再按一次會換新，舊的立刻失效。創辦人回 409（手機已有自己的捷徑） |
| `DELETE /my-runs/phone-key` | 停用金鑰 |
| `POST /my-runs/phone` | 唯一不用登入的一個：標題 `X-Upload-Key`，本文是 TCX 原檔。限制與 `POST /my-runs` 相同，金鑰不對回 401 |

## 手機捷徑的上傳金鑰（2026-12-24）
- 登入憑證幾分鐘就過期，捷徑沒辦法用，所以每位會員各有一把金鑰（表 `member_phone_key`，只存 SHA-256）。
- 金鑰只能「新增運動到自己的紀錄」，不能讀、不能刪、不能公開；外洩時按「停用」或重新產生就失效。
- 開發方法：先寫「金鑰只開自己的紀錄」「換新後舊的失效」「拿金鑰讀清單要 401」三個測試，再寫程式。先確認金鑰才讀檔案，避免陌生人用大檔案佔住伺服器。

## 開發方法（2026-12-24）
1. 不把會員資料放進 `health_workout`：那張表餵首頁統計、個人紀錄與預測，混在一起只要漏一個條件就會外洩。
2. 不存開始時間；重複判斷用雜湊鍵，另外同一天距離差 3%、時間差 5% 以內視為同一筆（`HealthWorkoutMatch`）。
3. 公開時心率改成空值，陣列長度不變，因為前端會檢查各陣列等長。
4. 資料表由後端啟動時建立；帳號沒有建表權限時會記錯誤，改用 `db/member_run.sql`。
5. 測試：`./mvnw test -Dtest='MyRunsWebTest,MemberRunStoreTest'`。儲存層用 H2 的 PostgreSQL 模式，未在真的 PostgreSQL 上自動測。

## 指標（2026-12-24）
- `MemberStats` 是純計算：一位會員的運動 → 與創辦人摘要相同的格式，沿用 `RunningStats` 和 `RunningRecords`，不另寫規則。每日數值（步數等）留空。
- 沒有路線的運動存 `route = null`：進指標，不能公開，也不會出現在路線清單。
- `member_run` 啟動時自動補欄位（`moving_s`、`moving_m`、`best_1k_s`、`best_5k_s`、`avg_hr`、`max_hr`、`profile`）；資料庫帳號沒有權限時手動執行 `db/member_run.sql`。
- 開發方法：先寫「只算本人的」「沒有路線不可公開」「舊表會補欄位」三個測試，再寫計算。測試在 `MemberRunStoreTest`、`MyRunsWebTest`。
