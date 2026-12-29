# iOS APNs 环境与通知合并

直接调用 Push REST API v3 时，`options.apns_production` 指定 iOS 通知的 APNs 环境。布尔值 `true` 选生产，`false` 选开发；对普通 REST 通知省略该字段时使用生产环境。使用服务端 SDK 的项目应单独检查 SDK 默认配置。

想让 APNs 把一条新通知与通知中心中的同组通知合并，可在 `options.apns_collapse_id` 使用相同的标识。APNs 匹配时用新内容更新原通知。标识上限是 64 字节。
