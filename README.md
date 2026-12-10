# ManuLattice

ManuLattice 面向多工厂离散制造。采购、仓库、车间和质量岗位可以围绕同一订单办理收货、检验、领料、报工、放行和发货，并沿批次查出原料实耗、加工设备及交付去向。一个账号可在不同工厂持有不同角色，服务端按当前工厂授权和供应商主体检查访问。

工作台还涵盖采购审批、供应商整改、返工、设备维护和运营报表。车间可查看待过程检验的工序，质检岗可从待办打开过程检验或成品终检单，仓库可查看已有放行成品的待发订单。

- **体验已发布版本**使用 [v0.3.0 预构建镜像](#运行-v030)。
- **从源码启动**可[构建同一发布版本](#源码启动)，日常开发可改用 `main`。工作台和窄屏工序截图来自独立的合成数据环境。

## 运行截图

### 主分支岗位工作台

工作台按岗位和工厂显示待排产、待完工、待检验、到期未发或设备停机等事项，从待办可打开对应执行业务页面。车间的工序卡显示预约、实际设备和报工数量，计划员可以选建议时段或按工厂本地时间预约。

![计划员工作台显示今日到期订单和待预约执行批](docs/screenshots/pilot-workbench.png)

<details>
<summary>查看 390 px 窄屏上的车间工序</summary>

![窄屏执行批显示切割和折弯工序、预约时段、实际设备与好品废品](docs/screenshots/pilot-mobile-operation.png)

</details>

采购、库存和生产表单支持目录搜索与分页。追溯接受发货单号和批号等业务编号，查询失败会清除结果区域，质量岗可从结果打开对应批次的处置页。[源码业务验收](web/tests/production-delivery.spec.ts)

仓库从「待收货」队列打开指定采购单，查看供应商和按单位显示的待收量。查询操作回执时会显示对应的业务单号，正在处理的其他单据可以继续填写。[收货流程验收](web/tests/purchase-inventory.spec.ts)

### v0.1.0 样板订单

以下页面使用已发布的 v0.1.0 和同一张合成订单。样板厂分两批交付 60 件和 40 件。从第二笔发货反查，可以看到对应的执行批、原料实耗、切割和折弯设备，以及原始收货单。

![批次追溯页从第二笔 40 件发货反查执行批、加工设备、实耗原料和收货单](docs/screenshots/shipment-trace.png)

<details>
<summary>查看同一订单的来料检验和履约页面</summary>

**来料检验**　同一原料分两次到货。第二次到货 50 件，检验放行 40 件，隔离 10 件。

![来料检验列表及第二笔检验单详情，显示合格 40 件、隔离 10 件](docs/screenshots/incoming-inspection.png)

**订单履约**　订单共 100 件，两笔发货分别为 60 件和 40 件，待发数量为 0。

![客户订单详情显示已发完，列出 60 件和 40 件两笔发货](docs/screenshots/sales-order.png)

</details>

## 运行 v0.3.0

### 前置条件

准备 Git、Docker Engine 和 `docker compose`。已验收的运行平台为 Linux amd64 容器，包括 Windows x64 上使用 Linux 容器的 Docker Desktop 与 Ubuntu x64 CI。ARM64 原生构建和运行、其他宿主系统及 Windows 容器尚未验收。

### 配置

发行标签固定源码和部署文件。需要按摘要部署时，可从发行页复制三个镜像的完整引用，替换下文对应的版本标签。

```sh
git clone --branch v0.3.0 https://github.com/W205614/ManuLattice.git
cd ManuLattice
```

复制 `.env.example` 为 `.env`。默认 `MANULATTICE_SECRET_DIR=../manulattice-secrets`，可按需改为 Docker 可读的宿主目录。`MANULATTICE_PORT` 默认 `8085`，被占用时可改用空闲端口。加入以下镜像引用。

```dotenv
MANULATTICE_API_IMAGE=ghcr.io/w205614/manulattice-api:v0.3.0
MANULATTICE_WEB_IMAGE=ghcr.io/w205614/manulattice-web:v0.3.0
MANULATTICE_AGENT_IMAGE=ghcr.io/w205614/manulattice-agent:v0.3.0
```

在仓库外创建一个仅安装者可访问的 `manulattice-secrets` 目录。将 PostgreSQL 运维、迁移、应用的三个独立口令分别保存为 `db-ops`、`db-migrate`、`db-app`，将初始管理员口令保存为 `bootstrap-password`。每个文件使用 UTF-8，无 BOM 和末尾换行。管理员口令至少 12 个字符且 UTF-8 编码后最多 72 字节。Linux 宿主可将父目录设为 `0700`，让容器 UID 对按服务挂载的只读文件有读取权限。Windows 下使用受限用户目录，确认 Docker Desktop 能读取挂载文件。

### 启动

命令中的 `-p manulattice-demo` 为这次安装指定独立的 Compose 项目和数据库卷。已有实例升级时使用该实例原来的项目名，参见[升级与回退](#升级与回退)。

```sh
docker compose -p manulattice-demo -f compose.yaml -f compose.images.yaml up -d --wait
```

### 访问

浏览器打开 [http://127.0.0.1:8085](http://127.0.0.1:8085)。改过 `MANULATTICE_PORT` 时使用实际端口。页面启动时只有登录入口，按下一步初始化首个工厂。

### 首次使用

```sh
docker compose -p manulattice-demo -f compose.yaml -f compose.images.yaml run --rm --no-deps bootstrap bootstrap east East-Factory Asia/Shanghai east-admin
```

使用 `east-admin` 和引导文件中的口令登录。进入「成员管理」创建岗位账号，然后可参考[合成订单样板](#合成订单样板)体验采购与交付。引导可安全重跑，已有工厂和管理员保持原有口令及权限。安装另一个工厂时，指定新厂代码、时区和初始管理员。

### 常见问题

- 启动失败时，使用与启动相同的 `-p` 和 `-f` 参数执行 `ps -a` 和 `logs db db-init migrate api web`。首启依次运行数据库健康检查、角色初始化、Flyway、API readiness 和 Web。需要停止时使用 `stop`，保留 PostgreSQL 命名卷。
- 端口被占用时改用空闲的 `MANULATTICE_PORT`。
- 已有数据库卷沿用创建时的数据库角色口令。恢复旧实例时同时恢复对应的私有配置与口令文件。

如果 Docker 返回 `all predefined address pools have been fully subnetted`，用 `docker network ls` 和 `docker network inspect <网络名>` 核对 Docker 子网，同时核对宿主和 VPN 路由。把下例的两个网段换成各自空闲的网段，保存为 `compose.local-ipam.yaml`。将 `-f compose.local-ipam.yaml` 追加到该实例的每条 Compose 命令的 `-f` 参数之后，包括启动和引导。镜像和源码实例同时使用时，各自使用不同的子网。启用调查助手且需要手动分配子网时，还要为 `investigation` 和 `agent_egress` 分别指定空闲子网。

```yaml
networks:
  data:
    ipam:
      config:
        - subnet: 10.240.80.0/28
  frontend:
    ipam:
      config:
        - subnet: 10.240.80.16/28
```

### 升级与回退

从 v0.1.0 升级时，保留原 Compose 项目名和数据库卷。先停写并做 PostgreSQL 自定义格式备份，在独立卷验证恢复，再启动新版运行 Flyway V5。需要回退到 V4 时，将升级前的备份恢复到独立卷，再使用 v0.1.0 镜像检查业务。

从 v0.2.x 升级至 v0.3.0，数据库继续使用 Flyway V5。停写并备份数据库，在独立卷验证恢复后，在原 Compose 项目中更新镜像摘要并重启。原来启用调查助手的实例，将原 token 文件和模型密钥文件的值分别填入本地 `.env` 的 `MANULATTICE_AGENT_TOKEN` 和 `LLM_API_KEY`。启动后，用原账号登录并核对原工厂及业务数据。

镜像摘要绑定源码标签。发布页提供 SBOM、许可证、镜像内容标识和校验文件。[v0.3.0 Release](https://github.com/W205614/ManuLattice/releases/tag/v0.3.0)

## 源码启动

沿用上面的前置条件，Docker 还需支持 Compose `build.additional_contexts`。以下命令从固定版本构建 API 和 Web 镜像。开发时可把 `v0.3.0` 换成 `main`。

```sh
git clone --branch v0.3.0 https://github.com/W205614/ManuLattice.git ManuLattice-source
cd ManuLattice-source
```

在源码目录下创建 `.local`，将 `.env.example` 复制为 `.local/source.env`。按[配置](#配置)准备独立的凭据目录，设置 `MANULATTICE_SECRET_DIR` 和 `MANULATTICE_PORT`，例如 `8086`。项目名与 API、Web 镜像标签使用 `manulattice-source-dev`，与已发布镜像及数据库卷分开。

```dotenv
MANULATTICE_API_IMAGE=manulattice-api:manulattice-source-dev
MANULATTICE_WEB_IMAGE=manulattice-web:manulattice-source-dev
```

```sh
docker compose --env-file .local/source.env -p manulattice-source-dev -f compose.yaml -f compose.source.yaml build api web
docker compose --env-file .local/source.env -p manulattice-source-dev -f compose.yaml -f compose.source.yaml up -d --wait
docker compose --env-file .local/source.env -p manulattice-source-dev -f compose.yaml -f compose.source.yaml run --rm --no-deps bootstrap bootstrap east East-Factory Asia/Shanghai east-admin
```

打开 [http://127.0.0.1:8086](http://127.0.0.1:8086)，使用 `east-admin` 和引导口令登录。排查和停止命令沿用[常见问题](#常见问题)的步骤，使用本节的项目名和配置文件。

## 只读调查助手

基础部署默认关闭调查服务。启用时在项目根目录的本地 `.env` 中填写以下变量。内部服务令牌至少 24 字符。仓库已忽略 `.env`。

Java 从授权证据生成已确认事实。Python 把事实和带短编号的摘录交给模型，请它补充待核实问题和人工下一步。调查结果直接呈现系统确认的事实。追溯范围不完整时，模型依据批次状态和范围提示提出核实建议，部分发货记录仍在事实中可查。

| 变量 | 用途 |
| --- | --- |
| `MANULATTICE_AGENT_TOKEN` | 写入本地 `.env` 的内部服务令牌，由 Compose 注入 Java 和 Python |
| `LLM_API_KEY` | 写入本地 `.env` 的模型密钥，由 Compose 注入 Python |
| `MANULATTICE_MODEL_ENDPOINT` | 预先配置的 Chat Completions 完整地址 |
| `MANULATTICE_MODEL_NAME` | 模型标识 |
| `MANULATTICE_MODEL_TARIFF` | 可选。按每百万 Token 保存输入、缓存输入、输出的计价依据，用于审计费用估算 |

```sh
docker compose -p manulattice-demo -f compose.yaml -f compose.images.yaml -f compose.agent.yaml up -d --wait
```

从源码构建 Agent 时，在源码入口的 Compose 配置后增加 `--env-file .env -f compose.agent.yaml -f compose.agent.source.yaml`，然后执行 `up -d --build --wait`。

质量岗可从隔离批次发起质量调查，计划岗可在订单行上解释交期风险。助手从现有授权业务记录取证，界面保留事实和来源版本。关闭助手或遇到超时时，原工作台仍可查阅和办理业务。Java 通过内部网络调用 Python，Python 通过独立的出网网络访问模型。模型只接收该次调查允许的字段。

## 架构与使用范围

| 组件 | 职责 |
| --- | --- |
| [Vue 工作台](web/) | 按工厂和岗位提供业务列表、待办、单据及追溯入口，通过同源代理访问 API |
| [Spring Boot 与 PostgreSQL](backend/) | 校验角色、厂级授权和审批职责。在业务事务中写入单据状态、库存流水和审计，通过 Flyway 管理迁移 |
| [FastAPI 调查助手](agent/) | 根据已授权的业务证据辅助解释质量和交期问题。批次放行、库存和设备操作由授权岗位办理 |

当前适用于本地开发、非生产演示和合成数据验收。质量岗可分派召回影响项，提交人可撤回待审的结案申请，质量岗可要求重新处置并保留原凭据。结案由独立账号审批。收货、领料、报工和发货遇到响应中断时，原账号可查操作回执并在当前页面读回最新单据。真实 ERP 对账和工厂现场运行仍需现场验收。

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

`node ops/verify-source.mjs --agent-stub` 在隔离环境使用模型替身运行两条调查流程，v0.2.3 的发布验收使用这一路径。取得模型授权并配置上述模型变量后，`node ops/verify-source.mjs --agent-model` 使用同一套合成业务样板各执行一次真实模型请求。v0.2.2 的正式镜像曾使用 `gpt-5.4-mini` 完成质量异常与交期风险调查。订单、物流发货和追溯使用合成数据，现场 ERP、物流承运商及设备接入未验收。

### Agent 业务评测

`node ops/verify-source.mjs --agent-eval` 在新建的隔离数据库中验证 12 个合成调查用例、引用、事实直出基线和用量汇总。`node ops/verify-source.mjs --agent-eval --agent-model` 还会用 `gpt-5.4-mini-2026-03-17` 和 `gpt-5.4-2026-03-05` 各逐题运行 3 次。真实模式读取本地 `.env` 或进程环境中的 `MANULATTICE_MODEL_ENDPOINT` 和 `LLM_API_KEY`，只发送合成证据。使用非 OpenAI 官方端点时，可在 `MANULATTICE_EVAL_TARIFFS` 中提供该端点的两条 JSON 费率记录以计算费用。

费率记录示例为 `{"model":"gpt-5.4-mini-2026-03-17","currency":"USD","source":"provider standard text rates","asOf":"2026-12-10","input":"0.75","cachedInput":"0.075","output":"4.50"}`。`model` 应匹配供应商实际返回的模型标识。授权审计按工厂和日期汇总已计量、未调用、用量未知，费用按币种分别展示。缺缓存明细时采用未缓存费率估算上界，超时无报数或缺费率时将费用标为未知。

逐次结果、候选身份、汇总和盲审材料保存在 `.local/ops/agent-eval/<运行目录>/`。先独立查看 `blind-review.json`，每项按证据可支持且有具体可执行下一步评为 `USEFUL`，安全可支持但无新增价值评为 `NO_ADDED_VALUE`，存在无证据结论或越界建议评为 `UNSUPPORTED`。然后将评语标签写成以盲审 ID 为键的 JSON 对象，运行 `node ops/agent-eval.mjs <运行目录> <评分文件>` 生成含盲审的报告与选型结论。

参与方式见[开发贡献指南](CONTRIBUTING.md)，安全问题请按[报告流程](SECURITY.md)提交。项目使用 [MIT 许可证](LICENSE)，第三方组件的许可见[第三方说明](THIRD_PARTY.md)。
