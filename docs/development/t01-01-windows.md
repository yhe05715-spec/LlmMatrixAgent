# T01-01 · Windows 原生环境预检

**检查结果已更新**　T01 仍未完成，业务工程尚未创建。主要入口为 [开发指南](getting-started.md)；任务状态见 [tasks.md](../specs/001-jpush-support-mvp/tasks.md)。此前检查记录中关于 pgvector 缺失、工具链不可用和数据库未核实的结论已被后续实测更新。

## 当前结果

| 项目 | 当前结果 |
|---|---|
| 本地入口 | Git Bash 在项目根目录执行 `source scripts/local-env.sh`，再运行 `matrix_check`。环境变量只作用于当前窗口。无需 IDEA 或 WSL。 |
| Java 与构建工具 | Git Bash 实测 JDK 21.0.11、Maven 3.9.16、Node 24.9.0、npm 11.6.0。系统默认 Java 17 保留。编译工具位于 `G:\workspace\LlmMatrixEnv\build`。 |
| 工作站 | Windows 11 x64，约 14.9 GiB 可见内存，Git 2.56.0。可用 VS Code 编辑。 |
| PostgreSQL | D 盘 PostgreSQL 18 已安装，服务使用本地 5432 端口。开发库 `llm_matrix_dev` 与测试库 `llm_matrix_test` 已初始化。 |
| pgvector | 1.0.0 已在 D 盘 PostgreSQL 18 的临时隔离库实测，1024 维写入成功，余弦自距为 0。临时库已停止。 |
| Ollama | Git Bash 实测 11434 返回 0.40.26。此前直接调用 qwen3-embedding:0.6b，中文问题与 registration_id 均返回 1024 维单位向量，摘要前缀 ac6da0dfba84。Spring AI 联调及质量评测待执行。 |
| 业务工程 | 尚未创建。应用构建、数据库迁移、接口和页面联调均未执行。 |

## 数据库初始化入口

本机 PostgreSQL 启动后，在已 source 脚本的 Git Bash 窗口运行：

```bash
matrix_setup_db
```

该命令在本地终端隐藏交互读取 `postgres` 密码，为缺失的开发库和测试库建库并启用 vector 扩展，然后检查 1024 维。密码不会作为命令参数传入。2026-12-27 已在本机 5432 上执行。两个库均返回 pgvector 1.0.0、dims=1024、self_distance=0。验证只创建会话临时表，应用低权限账号与 Flyway 迁移尚未配置。

## T01 状态

环境预检取得了新的工具与 pgvector 实测结果，但 T01 的工程创建和完整构建验收尚未进行，因此 T01 保持未完成。无 IDEA 或 WSL 依赖；后续以 Git Bash 启动入口继续验证。
