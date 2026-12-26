# 密碼與金鑰放在哪裡

一個密碼只有一份，放在叢集的 Secret；服務啟動時才讀。程式碼、建置過程與映像檔都不放。

```mermaid
flowchart LR
    S[(叢集 Secret<br>每個密碼一份)] -->|啟動時讀取| M[Maya]
    S -->|啟動時讀取| B[後端]
    S -->|啟動時讀取| G[Gateway]
    S -->|啟動時讀取| C[Consumer]
    R[Git 與建置過程] -->|只寫 Secret 的名稱| B
    R --> T{建置前的測試<br>有沒有包進密碼？}
    T -->|有| X[停止，不產生映像檔]
    T -->|沒有| I[映像檔]
    I --> B
```

| 密碼 | Secret／key | 誰在用 |
|---|---|---|
| 資料庫 | `postgres`／`postgres-password` | Maya、後端、Consumer、登入系統 |
| Redis | `redis-secret`／`redis-password` | Maya、後端、Gateway |
| RabbitMQ | `rabbitmq-credentials`／`RABBITMQ_DEFAULT_PASS` | 後端、Gateway、Consumer |
| 網站登入 client | `site-login-client`／`client-secret` | 後端、Gateway |
| AI 用量回報 | `ai-usage-ingest`／`AI_USAGE_INGEST_TOKEN` | Maya、後端 |
| OpenAI | `openai-credentials`／`OPENAI_API_KEY`（由 Jenkins 憑證寫入） | Maya |

## 開發方法

1. 新增密碼時，在 `k8s/*.yaml` 用 `secretKeyRef` 指到 Secret，不要寫 `value:`，也不要加進 Jenkins 的建置步驟。
2. `application.yml` 只寫 `${NAME:}`。預設值留空，不要放「開發用」密碼。
3. 測試會擋：後端與 Gateway 的 `ImageHasNoSecretsTest` 檢查打包後的設定檔，Maya 的 `tests/security/test_image_has_no_secrets.py` 檢查建置步驟與部署檔。失敗訊息只列名稱，不印內容。
4. 換密碼時改叢集的那一份，再重新啟動使用它的服務。資料庫、RabbitMQ 和登入 client 要先在該服務裡換好，再改 Secret。
5. 本機開發用自己的密碼，放在環境變數或 `infra/.env`（不進 Git）。
