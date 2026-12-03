# ManuLattice

ManuLattice 面向多工厂离散制造。当前开发阶段提供工厂级登录、岗位工作台、成员授权和审计。一个账号可在不同工厂持有不同角色，服务端按访问路径与数据库中的当前授权检查权限。

## 源码启动

准备 Git、运行 Linux 容器的 Docker Engine 和 Docker Compose v2。默认入口为本机 `http://127.0.0.1:8085`。将 `.env.example` 复制为 `.env` 后可调整端口和凭据目录。

在仓库外创建一个仅安装者可访问的 `manulattice-secrets` 目录。将 PostgreSQL 运维、迁移、应用的三个独立口令分别保存为 `db-ops`、`db-migrate`、`db-app`，将初始管理员口令保存为 `bootstrap-password`。每个文件使用 UTF-8，无 BOM 和末尾换行。管理员口令至少 12 个字符且 UTF-8 编码后最多 72 字节。Linux 宿主可将父目录设为 `0700`，让容器 UID 对按服务挂载的只读文件有读取权限。Windows 下使用受限用户目录，确认 Docker Desktop 能读取挂载文件。

```sh
docker compose -f compose.yaml -f compose.source.yaml build api web
docker compose -f compose.yaml -f compose.source.yaml up -d --wait
docker compose -f compose.yaml -f compose.source.yaml run --rm --no-deps bootstrap bootstrap east East-Factory Asia/Shanghai east-admin
```

使用 `east-admin` 和引导文件里的口令登录。在「成员管理」创建本厂操作与审批账号，或把已有内部账号纳入本厂并分配角色。另一个工厂由安装者使用独立管理员账号和口令执行同一引导命令。重复相同工厂、名称、时区及管理员参数只报告已初始化，有冲突的参数会报错。引导完成后，按安装流程保管初始口令文件。

首启会按数据库健康检查、角色初始化、Flyway 迁移、API readiness、Web 的顺序进行。API 日常使用低权限角色，数据库和 API 容器没有宿主端口。诊断启动可运行 `docker compose -f compose.yaml -f compose.source.yaml ps -a` 和 `docker compose -f compose.yaml -f compose.source.yaml logs db db-init migrate api web`。通过 `docker compose -f compose.yaml -f compose.source.yaml stop` 停止服务并保留命名卷。

当前交付为源码。 `compose.images.yaml` 用于指定未来通过验收的 API 和 Web 镜像引用。当前工作台只开放身份管理功能，工厂采购、库存、生产与 Agent 流程随开发阶段接入。

## 开发检查

后端使用 Java 21、Maven Wrapper、Spring Boot 4.1.3、Flyway 和 PostgreSQL 18.7。前端使用 Node 24、Vue 3 和 TypeScript，依赖由 `web/package-lock.json` 固定。

```sh
cd backend
./mvnw -B -ntp verify
cd ../web
npm ci
npm run build
npx playwright install chromium
cd ..
node ops/verify-stage1.mjs
```

Windows 下可用 `mvnw.cmd` 和 `npm.cmd` 执行相同检查。Maven 集成测试使用 Testcontainers 启动临时 PostgreSQL。验证脚本使用独立 Compose 项目、空卷、随机本机端口和临时凭据，运行后停止该项目并保留验证卷。脚本的输出会记录项目名。

项目使用 [MIT 许可证](LICENSE)。
