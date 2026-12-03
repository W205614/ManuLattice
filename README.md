# ManuLattice

ManuLattice 面向多工厂离散制造。工作台覆盖工厂成员授权、采购审批与收货、来料与过程检验、库存和批次、排产与执行、成品终检、隔离返工、供应商整改、设备维护、发货追溯和运营报表。一个账号可在不同工厂持有不同角色，服务端按当前工厂授权和供应商主体检查访问。

生产工作台接收客户订单、按发布 BOM 计算需求、确认设备预约、记录预留和线边实耗、办理报工与终检。仓管可按放行成品批分次发货，追溯页可以从发货明细回到执行工序、实际设备和来料收货，也可以从原料批查看后续产出和交付。

## 运行截图

以下是 v0.1.0 使用同一张合成订单实跑的页面。样板厂分两批交付 60 件和 40 件。从第二笔发货反查，可以看到对应的执行批、原料实耗、切割和折弯设备，以及原始收货单。[端到端验收脚本](web/tests/production-delivery.spec.ts)

![批次追溯页从第二笔 40 件发货反查执行批、加工设备、实耗原料和收货单](docs/screenshots/shipment-trace.png)

<details>
<summary>查看同一订单的来料检验和履约页面</summary>

**来料检验**　同一原料分两次到货。第二次到货 50 件，检验放行 40 件，隔离 10 件。

![来料检验列表及第二笔检验单详情，显示合格 40 件、隔离 10 件](docs/screenshots/incoming-inspection.png)

**订单履约**　订单共 100 件，两笔发货分别为 60 件和 40 件，待发数量为 0。

![客户订单详情显示已发完，列出 60 件和 40 件两笔发货](docs/screenshots/sales-order.png)

</details>

## 运行 v0.1.0

准备 Git、运行 Linux 容器的 Docker Engine 和 Docker Compose v2。公开镜像支持 Linux amd64，已从无登录环境拉取验收。默认入口为本机 [8085 端口](http://127.0.0.1:8085)。

```sh
git clone --branch v0.1.0 https://github.com/W205614/ManuLattice.git
cd ManuLattice
```

复制 `.env.example` 为 `.env`，按宿主机路径设置 `MANULATTICE_SECRET_DIR`，并加入这三个镜像引用。

```dotenv
MANULATTICE_API_IMAGE=ghcr.io/w205614/manulattice-api@sha256:0f45109e67a899be593f49cdd0e7baa72ce55bf94f7505dc7d8d06dbb8c67f59
MANULATTICE_WEB_IMAGE=ghcr.io/w205614/manulattice-web@sha256:1533e3e30e582e8a08f649d3783a455216c8f42744a47ac1d9bffb12e9a3fe9e
MANULATTICE_AGENT_IMAGE=ghcr.io/w205614/manulattice-agent@sha256:f9445c36948aa56d41ba60686245c88fbcc457e4eac7255fea7056a4b9f40b53
```

在仓库外创建一个仅安装者可访问的 `manulattice-secrets` 目录。将 PostgreSQL 运维、迁移、应用的三个独立口令分别保存为 `db-ops`、`db-migrate`、`db-app`，将初始管理员口令保存为 `bootstrap-password`。每个文件使用 UTF-8，无 BOM 和末尾换行。管理员口令至少 12 个字符且 UTF-8 编码后最多 72 字节。Linux 宿主可将父目录设为 `0700`，让容器 UID 对按服务挂载的只读文件有读取权限。Windows 下使用受限用户目录，确认 Docker Desktop 能读取挂载文件。

```sh
docker compose -f compose.yaml -f compose.images.yaml up -d --wait
docker compose -f compose.yaml -f compose.images.yaml run --rm --no-deps bootstrap bootstrap east East-Factory Asia/Shanghai east-admin
```

使用 `east-admin` 和引导文件中的口令登录。进入「成员管理」创建岗位账号。引导可安全重跑，已有工厂和管理员保持原有口令及权限。安装另一个工厂时，指定新厂代码、时区和初始管理员。

镜像摘要绑定源码标签。发布页提供 SBOM、许可证、镜像内容标识和校验文件。[v0.1.0 Release](https://github.com/W205614/ManuLattice/releases/tag/v0.1.0)

## 源码启动

将 `.env.example` 复制为 `.local/source.env`，设置宿主机凭据目录和独立的 Web 端口，例如 `8086`。源码实例使用项目名 `manulattice-source-dev`。

```sh
docker compose --env-file .local/source.env -p manulattice-source-dev -f compose.yaml -f compose.source.yaml build api web
docker compose --env-file .local/source.env -p manulattice-source-dev -f compose.yaml -f compose.source.yaml up -d --wait
docker compose --env-file .local/source.env -p manulattice-source-dev -f compose.yaml -f compose.source.yaml run --rm --no-deps bootstrap bootstrap east East-Factory Asia/Shanghai east-admin
```

首启依次运行数据库健康检查、角色初始化、Flyway、API readiness 和 Web。宿主端口仅绑定 Web 的 loopback 地址。启动失败时可在同一 Compose 配置上使用 `ps -a` 和 `logs db db-init migrate api web`。停止服务时使用 `stop`，继续保留 PostgreSQL 命名卷。

## 只读调查助手

基础部署默认关闭调查服务。启用前，在宿主机的受限目录准备一份至少 24 字符的内部服务令牌和一份模型服务密钥。设置以下变量的本机值。

| 变量 | 用途 |
| --- | --- |
| `MANULATTICE_AGENT_TOKEN_FILE` | 内部服务令牌文件路径，只有 Java 和 Python 挂载 |
| `MANULATTICE_MODEL_KEY_FILE` | 模型密钥文件路径，只有 Python 挂载 |
| `MANULATTICE_MODEL_ENDPOINT` | 预先配置的 Chat Completions 完整地址 |
| `MANULATTICE_MODEL_NAME` | 模型标识 |

```sh
docker compose -f compose.yaml -f compose.images.yaml -f compose.agent.yaml up -d --wait
```

从源码构建 Agent 时，在源码入口的 Compose 配置后增加 `-f compose.agent.yaml -f compose.agent.source.yaml`，然后执行 `up -d --build --wait`。

质量岗可从隔离批次发起质量调查，计划岗可在订单行上解释交期风险。助手从现有授权业务记录取证，界面保留事实和来源版本。关闭助手或遇到超时时，原工作台仍可查阅和办理业务。Python 服务使用内部网络，模型只接收该次调查允许的字段。

## 合成订单样板

在采购岗位录入物料、库位、供应商和来料规格。发布规格后，采购员提交申请，采购审批员使用独立账号批准，采购员生成并发送订单。仓管分别登记 60 件与 50 件到货，质检员提交结果，质量审批员分别放行 60 件和 40 件。库存工作台由此显示 100 件可用与 10 件隔离。需要办调拨或盘点时，从已放行余额进入操作，并在流水中查看来源。

生产和终检完成后可分别发货 60 件和 40 件。追溯第二笔发货能找到对应的执行批及第二笔来料。质量调查样板能核对这批原料关联的 40 件成品、40 件已发和 10 件隔离余量。该流程使用合成数据，日常实例由安装者自行引导和分配权限。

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
