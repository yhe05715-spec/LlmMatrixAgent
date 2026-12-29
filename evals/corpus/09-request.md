# Push API 方法和鉴权错误

标准发送入口是 `POST https://api.jpush.cn/v3/push`，请求体使用 JSON，鉴权走 HTTP Basic。GET 不是发送方法；方法错误可收到 HTTP 405 和业务错误码 `1001`。

若服务返回业务错误码 `1004`、HTTP 401，排查基本鉴权使用的 AppKey 和 MasterSecret 是否与当前应用匹配。不要在聊天、工单正文或日志中贴出凭据。
