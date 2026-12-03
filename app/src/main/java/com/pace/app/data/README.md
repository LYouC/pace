# 工作区数据

提供可订阅的工作区状态。当前工作区存于应用进程，初始为空。

| 文件 | 职责 |
| --- | --- |
| [WorkspaceRepository.kt](WorkspaceRepository.kt) | `WorkspaceRepository.snapshot` 和初始工作区投影的数据形状 |
| [InMemoryWorkspace.kt](InMemoryWorkspace.kt) | 发布由应用容器提供的初始快照 |

应用容器创建实现，ViewModel 观察快照。接入 Room 时依据交接里的事务和投影约定完善仓库接口。
