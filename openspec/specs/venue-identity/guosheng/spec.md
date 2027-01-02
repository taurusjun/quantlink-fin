# venue-identity/guosheng Specification

## Purpose
定义 CTP 仿真柜台在代码、配置、数据库、部署和文档中的统一国盛命名标识，避免旧标识残留与跨组件引用不一致。

## Requirements

### Requirement: 旧标识统一改名为国盛标识
系统 SHALL 将所有 CTP 仿真柜台旧标识统一改为国盛标识：场所 `SIMGUOSHENG`、账户 `TEST-GUOSHENG`、RuntimeAgent `agent-guosheng-01`、ORS `ors-guosheng-test-guosheng`、英文 `Guosheng/guosheng`、中文 `国盛`；MUST NOT 保留任何旧柜台名、旧账户名、旧配置名或兼容映射/双写路径。

#### Scenario: 仓库文本与配置检查
- **WHEN** 对仓库已跟踪文本文件、SQL、部署配置和文档执行旧标识残留检查
- **THEN** active 文本与配置均只使用国盛新标识，不再出现任何旧柜台/账户/Agent/ORS 名称

#### Scenario: 运行配置身份一致
- **WHEN** 190 部署环境启动控制面、RuntimeAgent、ORS 与 CTP Adapter
- **THEN** 活跃配置和数据库中场所为 `SIMGUOSHENG`、账户为 `TEST-GUOSHENG`、agent 为 `agent-guosheng-01`、ORS 为 `ors-guosheng-test-guosheng`，配置文件名、服务名、健康文件和控制面 API 显示一致

### Requirement: 改名不改变协议和流编号
系统 SHALL 仅修改名称标识及其引用关系，MUST 保持 SBE schema、Aeron 流编号（包括 `2013/2015/2016/2017` 等）和 CTP SDK 协议不变。

#### Scenario: 二进制与流契约保持不变
- **WHEN** 改名后运行既有 C++/Java 编解码和相关测试
- **THEN** stream 数值、消息字段和协议编解码结果不变，只有标识名称和配置引用更新

### Requirement: 历史与二进制文档处理边界
系统 SHALL 更新仓库中的文本型文档、代码、配置、SQL 和 `.archify` 文本内容；MUST NOT 尝试改写二进制 `.docx`/图片文件内容，也不改写 Git 历史提交。

#### Scenario: 回归检查
- **WHEN** 改名完成后检查文本残留与文件清单
- **THEN** 文本型 active 文件无旧标识，二进制历史文档内容和 Git 历史保持原样并记录为已知范围外项
