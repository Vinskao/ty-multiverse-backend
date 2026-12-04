# JWT 授權規則觀察模式

```mermaid
flowchart LR
    A[Bearer token] --> B[既有 JWT decoder]
    B -->|驗證通過| C[記錄候選規則差異]
    C --> D[原 JWT 交給既有授權]
    B -->|驗證失敗| E[既有錯誤回應]
```

## 開發方法

1. 測試使用合成 JWT，驗證不符合候選規則時記錄固定原因碼並回傳原 JWT。執行 `mvn -Dtest=JwtPolicyObservationTest test`。
2. 預設關閉。在測試環境設定 `JWT_POLICY_OBSERVE=true` 與 `JWT_POLICY_EXPECTED_AUDIENCE`，後者填入已核對的服務 audience。缺少 audience 時維持關閉。issuer 沿用同一個 Keycloak base URL 及 realm。候選規則假設 audience 同時是受信任的應用 client ID，並接受既有 realm 管理角色。audience 的判斷與 Maya 相同：token 的 `aud` 包含該 client，或 `azp` 等於該 client 即視為符合，因為 Keycloak 預設不一定把 client 放進 `aud`。正式環境的網站 client 是 `peoplesystem`（realm `PeopleSystem`）。
3. 比對開關前後的 HTTP 狀態，驗證一般登入、受保護讀取和管理操作。`jwt_policy_observation` 事件格式為 `reason=<原因碼> azp=<簽發 client> route=<METHOD /路徑>`：`azp` 只接受英數與 `._-`，否則記 `invalid`，沒有就記 `none`；`route` 不含查詢參數，數字、UUID、含 `@` 或過長的片段會換成 `:id`；不記錄 token、帳號或完整 claims。彙整時用 `reason` 加 `azp` 加 `route` 分組，就能回答「哪個 client 打哪條路由，在嚴格規則下會被拒絕」。Gateway 開啟觀察時會多註冊一個 `ServerWebExchangeContextFilter`，讓 decoder 取得路由。事件表示既有 JWT decoder 接受過該 token，API 最終授權結果仍由既有規則決定。
4. 先核對各服務的合法 token 與測試環境結果，再開啟正式的觀察設定。設回 `JWT_POLICY_OBSERVE=false` 並重新部署即可停止記錄。強制執行需要獨立變更。
