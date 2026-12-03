# Agent

为后续会话与工具执行提供可替换的模型传输入口。初始实现按固定顺序发出虚构回复片段。

| 文件 | 职责 |
| --- | --- |
| [ModelTransport.kt](ModelTransport.kt) | `stream(userMessage)` 返回供调用方订阅的文本流 |
| [FakeModelTransport.kt](FakeModelTransport.kt) | 用可注入的片段驱动确定性 JVM 验证 |

容器提供传输实例。请求循环、工具协议、错误与授权状态随交接阶段 5 和 6 接入。接口扩充时同步此页和验收标准。
