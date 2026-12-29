# Windows 原生开发指南

**当前状态**　T01-01 环境预检已完成。四个工程已实现。使用 JDK 21、Maven 3.9、Node 24、Python 3.10+、PowerShell 7.4+、PostgreSQL 18 + pgvector 和 Ollama。日常入口使用 Git Bash，不需要 IDEA 或 WSL。

## 1. 检查本机环境

在项目根目录打开 Git Bash：

```bash
source scripts/local-env.sh
matrix_check
```

脚本仅调整当前 Bash 窗口的 JAVA_HOME 和 PATH，并检查 Java、Maven、Node、PostgreSQL 连接及本机 Ollama。

## 2. 初始化本地数据库

本机 PostgreSQL 18 监听 127.0.0.1:5432。开发库 `llm_matrix_dev` 和测试库 `llm_matrix_test` 已初始化。如需复验，可在同一 Git Bash 窗口执行以下命令。

```bash
matrix_setup_db
```

脚本优先使用已有授权，必要时在终端隐藏交互读取本地 `postgres` 密码，并创建缺失的两库、启用 pgvector，再检查 1024 维向量。不要把密码写进命令或文件。

pgvector 1.0.0 已通过 D 盘 PostgreSQL 18 的临时隔离库实测，1024 维写入成功，余弦自距为 0；临时库已停止。开发库和测试库也已分别通过同样的验证。

## 3. 首次配置和日常运行

新机器在初始化两库后运行 `pwsh -NoProfile -File scripts/provision.ps1`，交互输入本机数据库管理员密码。脚本建立独立应用角色和 matrix 模式，凭据以当前 Windows 用户加密保存在 .local。已初始化的机器无需重复操作。请勿删除凭据或复制到其他电脑。

```bash
ollama pull qwen3-embedding:0.6b
ollama pull qwen3:1.7b
source scripts/local-env.sh
matrix_build
matrix_up
matrix_status
# 结束时
matrix_stop
```

PowerShell 等价命令为 `pwsh -NoProfile -File scripts/local.ps1 up dev local`，可将 up 替换为 build、status、stop。local 模式由本机 qwen3:1.7b 选择证据，返回原文摘录。cloud 模式使用 DeepSeek 组织答案。更换环境前先停止当前实例。日志和 PID 位于 .local。每次启动覆盖运行日志。重建前先停止服务，避免 Windows 锁定 JAR。

- [管理台](http://127.0.0.1:5173/) 调用 8082，上传公开 Markdown 后自动发布。生产来源限定为 docs.jiguang.cn 的 HTTPS 链接。没有登录，仅限本机。不要上传内部资料。
- [访客页面](http://127.0.0.1:5174/) 调用 8081。只有客服后端连接中台 8080。可先运行检索测试核对片段，再问同一问题。
- `matrix_up test local` 使用测试库，允许 example.invalid 测试来源。评测样例以 example.invalid 标识。管理台列表的「查看样例原文」打开当前生效的 Markdown，实际文档请填写可访问的原文链接。
- `matrix_up test mock` 仅替换生成接口。空测试库可运行 `pwsh -NoProfile -File scripts/local.ps1 smoke test mock`，会下架自建样例。已有生效评测资料时请使用[冻结评测](../../evals/README.md)，不要清库。
- `pwsh -NoProfile -File scripts/set-deepseek.ps1` 隐藏输入并验证密钥，随后可显式 `matrix_up dev cloud`。云模式默认调用 `deepseek-flash`，可通过环境变量 `DEEPSEEK_MODEL` 指定账号可用的模型。只允许已授权公开信息外发。
- 在 JDK 21 环境运行 `pwsh -NoProfile -File scripts/verify-postgres.ps1`，使用临时 PostgreSQL 55432 运行含数据库测试的中台 clean verify。默认安装目录 D:/PostgreSQL/18/bin，可用 -PgBin 覆盖。常规 Maven 构建跳过依赖隔离库的测试。单独运行以下三项可避免污染已有评测知识库。

```powershell
# 先构建两份 JAR，确保当前终端 JAVA_HOME 是 Windows JDK 21，Ollama 已启动
# 使用刚构建的中台 JAR，在临时库验证知识库与应用管理接口，无需模型
pwsh -NoProfile -File scripts/verify-postgres.ps1 -Mode catalog
pwsh -NoProfile -File scripts/verify-postgres.ps1 -Mode smoke
# 从本机测试库备份 matrix 模式，恢复到临时库并核对记录数和向量维度
pwsh -NoProfile -File scripts/verify-postgres.ps1 -Mode restore
```

[环境检查历史](t01-01-windows.md) · [验收记录](../specs/001-jpush-support-mvp/acceptance.md)
