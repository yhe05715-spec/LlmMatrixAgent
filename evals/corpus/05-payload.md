# 通知和应用内自定义消息

希望系统展示通知时使用 `notification`。要把内容交给 App 自己处理，可以使用自定义 `message`。自定义消息由 SDK 转交应用，系统不会因收到这一部分内容而自动展示通知。

普通 Push API v3 请求可单独发送 `notification`、单独发送 `message`，也可以在同一次请求中同时发送这两部分。只发送 `message` 时仍需填写 `message.msg_content`，其值为字符串；可通过 `message.extras` JSON 对象加业务参数。
