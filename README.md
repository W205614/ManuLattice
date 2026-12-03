# ManuLattice

ManuLattice 面向多工厂离散制造。工作台覆盖工厂成员授权、采购审批与收货、来料与过程检验、库存和批次、排产与执行、成品终检、隔离返工、供应商整改、设备维护、发货追溯和运营报表。一个账号可在不同工厂持有不同角色，服务端按当前工厂授权和供应商主体检查访问。

生产工作台接收客户订单、按发布 BOM 计算需求、确认设备预约、记录预留和线边实耗、办理报工与终检。仓管可按放行成品批分次发货，追溯页可以从发货明细回到执行工序、实际设备和来料收货，也可以从原料批查看后续产出和交付。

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

当前交付为源码。 `compose.images.yaml` 用于指定通过验收的 API 和 Web 镜像引用。

## 只读调查助手

基础部署默认关闭调查服务。启用前，在宿主机的受限目录准备一份至少 24 字符的内部服务令牌和一份模型服务密钥。设置以下变量的本机值。

| 变量 | 用途 |
| --- | --- |
| `MANULATTICE_AGENT_TOKEN_FILE` | 内部服务令牌文件路径，只有 Java 和 Python 挂载 |
| `MANULATTICE_MODEL_KEY_FILE` | 模型密钥文件路径，只有 Python 挂载 |
| `MANULATTICE_MODEL_ENDPOINT` | 预先配置的 Chat Completions 完整地址 |
| `MANULATTICE_MODEL_NAME` | 模型标识 |

```sh
docker compose -f compose.yaml -f compose.source.yaml -f compose.agent.yaml -f compose.agent.source.yaml up -d --build --wait
```

质量岗可从隔离批次发起质量调查，计划岗可在订单行上解释交期风险。助手从现有授权业务记录取证，界面保留事实和来源版本。关闭助手或遇到超时时，原工作台仍可查阅和办理业务。Python 服务使用内部网络，模型只接收该次调查允许的字段。

在采购岗位录入物料、库位、供应商和来料规格。发布规格后，采购员提交申请，采购审批员使用独立账号批准，采购员生成并发送订单。仓管分别登记 60 件与 50 件到货，质检员提交结果，质量审批员分别放行 60 件和 40 件。库存工作台由此显示 100 件可用与 10 件隔离。需要办调拨或盘点时，从已放行余额进入操作，并在流水中查看来源。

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
node ops/verify-source.mjs
```

Windows 下可用 `mvnw.cmd` 和 `npm.cmd` 执行相同检查。Maven 集成测试使用 Testcontainers 启动临时 PostgreSQL。验证脚本使用独立 Compose 项目、空卷、随机本机端口和临时凭据，运行后停止该项目并保留验证卷。脚本的输出会记录项目名。

`node ops/verify-source.mjs --agent-stub` 在隔离环境运行受控模型替身和两条调查流程。取得模型授权并配置上述模型变量后，`node ops/verify-source.mjs --agent-model` 使用同一套合成业务样板各执行一次真实模型请求。

项目使用 [MIT 许可证](LICENSE)。
