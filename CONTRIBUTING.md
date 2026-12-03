# 参与开发

现有体系按厂级权限、业务事务、检查和发布入口维护。开始工作前从 README 的源码入口确认运行环境和相应角色，使用隔离项目及合成数据复现行为。

提交业务变更时，说明受影响流程以及已运行的检查。后端使用 Maven Wrapper 和真实 PostgreSQL 集成测试，前端使用 `npm ci`、`npm run build` 与 Playwright。Agent 变更还应运行 Python 契约测试和 `node ops/verify-source.mjs --agent-stub`。涉及库存、状态审批或排产的改动应核对失败和并发场景。

公开贡献只包含源码、合成夹具和可分发说明。真实凭据、业务数据、内部运行日志和恢复集保存在仓库之外。应用发布采用 OCI 镜像，镜像和 SBOM 关联同一版本的 Git 标签。
