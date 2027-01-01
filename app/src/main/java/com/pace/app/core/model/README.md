# 模型服务

[ModelSettingsStore.kt](ModelSettingsStore.kt) 保存 HTTPS 地址、模型名、可选思考强度和加密 API Key。思考强度保存时去掉首尾空白，模型或服务地址变更时沿用原值。连接测试和保存共用表单校验，同地址可沿用已保存的 Key。测试使用表单草稿，保存操作才会更新本机设置。凭据文件排除在云备份和设备传输之外。

[KoogModelTransport.kt](KoogModelTransport.kt) 统一构建模型、请求参数、HTTPS 客户端和流式执行器，处理重试与错误分类。[ReplyPreview.kt](ReplyPreview.kt) 只描述流式状态。连接测试使用固定样例和空工具列表。具体功能在调用时提供提示和允许的工具，传输层不读取工作区或保存历史。

配置沿用 models 文件与原密钥别名。验证连接测试、保存和重开，涉及任务 Agent 时用 AgentProtocolTest 验证 HTTPS 模型桩、重试和增量文本。
