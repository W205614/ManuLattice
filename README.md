# ManuLattice

**面向多工厂离散制造的运营平台。** 采购、仓储、车间、质量和销售围绕同一张订单协作。从一笔发货可以反查实际投入的原料、加工设备和收货单，也可以从受影响批次追到客户交付、隔离和召回记录。

- **岗位工作台**按工厂和角色展示采购审批、收货、盘点、工单、检验、维修及交付风险。选择任务可打开对应单据。移动端可直接办理车间工序。
- **订单履约**区分待生产、执行中、待终检、隔离、可发货和已短交数量。已确认的成品盘亏释放对应补产额度，订单成品禁止维修领用。
- **AI 调查助手**按授权解释交期风险和质量异常，列出已核实事实、引用和需要人工确认的事项。系统保留业务审批边界。

[运行 v0.4.0](#运行-v040) · [源码启动](#源码启动) · [模型配置](#只读调查助手) · [业务评测](#agent-业务评测) · [升级与回退](#升级与回退)

## 运行截图

### 从交付风险进入调查

计划员从工作台看到待预约的执行批和有交付风险的订单。进入调查助手可以核对已发、待发、原料缺口和承诺日期。所有截图均来自 v0.4.0 正式镜像，使用合成数据。

![计划员工作台显示一笔交付风险和一个待预约执行批](docs/screenshots/pilot-workbench.png)

第一批 60 件发货后，调查助手把已确认事实、待核实项和人工下一步分开呈现。订单仍在承诺期内，待发 40 件，缺料 40 件。

![按订单号核对交期风险和授权证据](docs/screenshots/investigation.png)

### 从发货反查实耗

样板厂把 100 件订单分为 60 件和 40 件交付。从第二笔发货反查，展开执行批可以看到实际投入的原料、用量及切割和折弯设备。

![第二笔发货关联执行批及其投入的原料和加工设备](docs/screenshots/shipment-trace.png)

<details>
<summary>查看车间操作、订单交付和来料检验</summary>

操作员在手机宽度下核对第二批 40 件的实际设备、工序结果和领料记录。

<img src="docs/screenshots/pilot-mobile-operation.png" alt="390 像素宽度下的执行批和工序卡片" width="320">

客户订单已发完，可核对两笔发货单。

![订单订购 100 件，分两次发完](docs/screenshots/sales-order.png)

另一个采购样板中，东厂对 50 件到货批准放行 40 件、隔离 10 件。

![来料检验审批结果](docs/screenshots/incoming-inspection.png)

</details>

## 运行 v0.4.0

### 前置条件

准备 Git、Docker Engine 和 Compose v2（`docker compose`），并确保可访问 GHCR 和 Docker Hub。已在 Windows x64 Docker Desktop 和 Ubuntu x64 CI 验收 Linux amd64 容器。ARM64 原生运行和 Windows 容器尚未验收。

### 配置

发行标签固定源码和部署文件。三个应用镜像公开可拉取。需要按摘要部署时，可从发布页复制完整引用，替换下文对应的版本标签。[v0.4.0 Release](https://github.com/W205614/ManuLattice/releases/tag/v0.4.0)

```sh
git clone --branch v0.4.0 https://github.com/W205614/ManuLattice.git
cd ManuLattice
```

复制 `.env.example` 为 `.env`。默认 `MANULATTICE_SECRET_DIR=../manulattice-secrets`，可按需改为 Docker 可读的宿主目录。`MANULATTICE_PORT` 默认 `8085`，被占用时可改用空闲端口。加入以下镜像引用。

```dotenv
MANULATTICE_API_IMAGE=ghcr.io/w205614/manulattice-api:v0.4.0
MANULATTICE_WEB_IMAGE=ghcr.io/w205614/manulattice-web:v0.4.0
MANULATTICE_AGENT_IMAGE=ghcr.io/w205614/manulattice-agent:v0.4.0
```

在仓库外创建一个仅安装者可访问的 `manulattice-secrets` 目录。将 PostgreSQL 运维、迁移、应用的三个独立口令分别保存为 `db-ops`、`db-migrate`、`db-app`，将初始管理员口令保存为 `bootstrap-password`。每个文件使用 UTF-8，无 BOM 和末尾换行。管理员口令至少 12 个字符且 UTF-8 编码后最多 72 字节。Linux 宿主可将父目录设为 `0700`，让容器 UID 对按服务挂载的只读文件有读取权限。Windows 下使用受限用户目录，确认 Docker Desktop 能读取挂载文件。

### 启动

命令中的 `-p manulattice-demo` 为这次安装指定独立的 Compose 项目和数据库卷。已有实例升级时使用该实例原来的项目名，参见[升级与回退](#升级与回退)。

```sh
docker compose -p manulattice-demo -f compose.yaml -f compose.images.yaml pull
docker compose -p manulattice-demo -f compose.yaml -f compose.images.yaml up -d --no-build --wait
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

v0.4.0 需要 Flyway V6。原 v0.3.1 Alpine 实例先停写、备份并在独立空卷验证恢复，再使用相同的 Compose 项目名及新镜像运行启动命令。迁移会补回未关闭工单上历史盘亏和维修领用占用的成品额度，并使已结束执行批的待审异常申请失效。升级后核对工单额度、库存流水、成员和异常单。回退须停写，保全升级后的新增数据，再用原 V5 卷或恢复到独立新卷的升级前备份和原镜像启动。不要让旧应用连接已迁移的 V6 库。

报表 API 的 `incoming` 改为按基础单位分组的数组，每项含 `unit`、`numerator`、`denominator`。订单行的 `pending` 表示仍需发货量，`shortfall` 表示短交结清的未履约量。Web 和 API 需一起升级。

已有 Trixie 实例按[数据库迁移与回退步骤](docs/postgresql-alpine-upgrade.md)将备份恢复到新卷，再启动 v0.4.0。新配置使用 PostgreSQL 18.7 Alpine 和独立的 `<项目名>_database_alpine` 卷。切换前核对原账号、Flyway 版本和关键业务数据，并保留原 Trixie 卷与启动配置用于回退。

从 v0.1.0 升级时，可先参考 [v0.3.0 的升级说明](https://github.com/W205614/ManuLattice/blob/8f7c6689d4e0d65362bee39e44071ec2be55b5ee/README.md#升级与回退)完成 Flyway V5 迁移。已启用调查助手的较早版本，请将内部令牌和模型密钥放在本地 `.env` 的 `MANULATTICE_AGENT_TOKEN` 和 `LLM_API_KEY`。

发布页提供 API、Web 和 Agent 的镜像摘要、SBOM、许可证和校验文件。[v0.4.0 Release](https://github.com/W205614/ManuLattice/releases/tag/v0.4.0)

## 源码启动

沿用上面的前置条件，Compose 还需支持 `build.additional_contexts`。以下命令从固定版本构建 API 和 Web 镜像。开发时可把 `v0.4.0` 换成 `main`。

```sh
git clone --branch v0.4.0 https://github.com/W205614/ManuLattice.git ManuLattice-source
cd ManuLattice-source
```

在源码检出中把 `.env.example` 复制为 `.env`。按[配置](#配置)准备独立的凭据目录，设置 `MANULATTICE_SECRET_DIR` 和 `MANULATTICE_PORT`。以下项目名和本地镜像标签与预构建镜像实例分开。`MANULATTICE_AGENT_IMAGE` 留给可选的源码 Agent 构建。

```dotenv
MANULATTICE_PORT=8086
MANULATTICE_SECRET_DIR=../manulattice-source-dev-secrets
MANULATTICE_API_IMAGE=manulattice-api:manulattice-source-dev
MANULATTICE_WEB_IMAGE=manulattice-web:manulattice-source-dev
MANULATTICE_AGENT_IMAGE=manulattice-agent:manulattice-source-dev
```

```sh
docker compose -p manulattice-source-dev -f compose.yaml -f compose.source.yaml build api web
docker compose -p manulattice-source-dev -f compose.yaml -f compose.source.yaml up -d --no-build --wait
docker compose -p manulattice-source-dev -f compose.yaml -f compose.source.yaml run --rm --no-deps bootstrap bootstrap east East-Factory Asia/Shanghai east-admin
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

源码实例使用同一个本地 `.env`，将源码配置和两个 Agent 文件一并传给 Compose。

```sh
docker compose -p manulattice-source-dev -f compose.yaml -f compose.source.yaml -f compose.agent.yaml -f compose.agent.source.yaml up -d --build --wait
```

质量岗可从隔离批次发起质量调查，计划岗可在订单行上解释交期风险。助手从现有授权业务记录取证，界面保留事实和来源版本。关闭助手或遇到超时时，原工作台仍可查阅和办理业务。Java 通过内部网络调用 Python，Python 通过独立的出网网络访问模型。模型只接收该次调查允许的字段。

工厂身份管理员可在「授权审计 → Agent 调查用量与费用」按日期查询模型、Token、调用状态和估算费用。单次记录还显示耗时。用量按已计量、未调用和未知分类，估算按币种汇总。缺缓存明细时用未缓存费率估计上界，缺少用量或费率时显示未知。费用按配置的费率计算，以供应商账单为准。调查失败时可用相同的 Compose 配置执行 `logs agent api`，核对模型地址、模型标识和出网连通性。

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

后端使用 Java 21、Maven Wrapper、Spring Boot 4.1.3、Flyway 和 PostgreSQL 18.7 Alpine。CI 使用 Node.js 24.19.0。前端使用 Vue 3 和 TypeScript，依赖由 `web/package-lock.json` 固定。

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

`node ops/verify-source.mjs --agent-stub` 用模型替身验证两类调查。获得模型授权并配置本地 `.env` 后，`node ops/verify-source.mjs --agent-model` 在同一套合成样板上各执行一次真实请求。要验证指定镜像，先拉取镜像，再将 `MANULATTICE_API_IMAGE`、`MANULATTICE_WEB_IMAGE` 和 `MANULATTICE_AGENT_IMAGE` 导出到当前 Shell，运行 `node ops/verify-source.mjs --images --agent-model`。

### 发布验收

#### v0.4.0

[发布工作流](https://github.com/W205614/ManuLattice/actions/runs/49065999432)对候选镜像完成浏览器回归、运行时依赖与凭据扫描。发布后，按摘要匿名拉取的 Linux amd64 镜像通过 3 项 Chromium 回归、数据库容器重建和冷启动读回。另用 13 个合成账号在 1440、768 和 390 像素下检查各岗位可见的入口、导航、表单和页面宽度。调查助手订单行另测 320 至 1440 像素的 9 种宽度。以上均为浏览器测试，现场手持终端和工厂系统对接需单独验收。

| 正式镜像调查 | 模型 | 输入 / 输出 Token | 端到端耗时（ms） |
| --- | --- | ---: | ---: |
| 交期风险 | gpt-5.4-mini-2026-03-17 | 494 / 127 | 2364 |
| 质量异常 | gpt-5.4-mini-2026-03-17 | 645 / 184 | 2525 |

升级演练将 v0.3.1 备份在独立卷恢复并迁移到 V6。该实例没有历史生产单据，62 张表中仅 Flyway 记录变化。含历史盘亏和维修领用的合成库另行验证了额度释放及库存流水不变。

#### v0.3.1 历史验收

发布 CI 验证了三份应用镜像，并完成运行时依赖和凭据扫描。按摘要匿名拉取正式镜像后，在 Windows x64 Docker Desktop 上复跑 3 项浏览器用例，覆盖厂级权限、采购与库存、生产交付、质量追溯及保养。重建隔离 PostgreSQL 容器后，冷启动和数据读回通过。[OCI 发布 CI](https://github.com/W205614/ManuLattice/actions/runs/48715223517)

质量异常和交期风险调查均使用合成证据，由 gpt-5.4-mini-2026-03-17 完成。

| 正式镜像调查 | 输入 / 输出 Token | 耗时（ms） |
| --- | ---: | ---: |
| 交期风险 | 442 / 205 | 4481 |
| 质量异常 | 645 / 233 | 2716 |

一个 v0.3.0 实例的备份已恢复到独立 Alpine 卷，恢复前后的应用表记录逐表核对一致。原账号登录、成员管理和调查用量审计通过。已有 Trixie 实例按[数据库迁移步骤](docs/postgresql-alpine-upgrade.md)升级。

#### v0.3.0 历史验收

v0.3.0 的发布 CI 用模型替身运行了 3 项浏览器用例，并对同一批候选镜像完成运行时依赖和凭据扫描。正式 GHCR 镜像匿名拉取后，在 Windows x64 Docker Desktop 上用真实 `gpt-5.4-mini-2026-03-17` 复跑了这 3 项用例，覆盖工厂权限、采购收货、生产质检、分批发货、追溯召回和设备保养。重建隔离数据库容器后，冷启动和业务数据读回通过。[发布 CI](https://github.com/W205614/ManuLattice/actions/runs/48533254397)

| 正式镜像调查 | 核对结果 | 输入 / 输出 Token |
| --- | --- | --- |
| 交期风险 | 已发 60 件、待发 40 件、缺料 40 件，尚未逾期 | 442 / 196 |
| 质量异常 | 相关成品已发 40 件、原料隔离 10 件，核对授权整改证据和引用 | 645 / 247 |

验收使用合成数据。现场 ERP、物流承运商和设备接入需要另行验收。

### Agent 业务评测

`node ops/verify-source.mjs --agent-eval` 在新建的隔离数据库中验证 17 个合成调查用例（6 个质量、11 个交期）、引用、事实直出基线和用量汇总。`node ops/verify-source.mjs --agent-eval --agent-model` 还会用 `gpt-5.4-mini-2026-03-17` 和 `gpt-5.4-2026-03-05` 各逐题运行 3 次，合计 102 次。真实模式读取本地 `.env` 或进程环境中的 `MANULATTICE_MODEL_ENDPOINT` 和 `LLM_API_KEY`，只发送合成证据。使用非 OpenAI 官方端点时，可在 `MANULATTICE_EVAL_TARIFFS` 中提供该端点的两条 JSON 费率记录以计算费用。

`MANULATTICE_MODEL_TARIFF` 接受单个 JSON 费率记录，`MANULATTICE_EVAL_TARIFFS` 接受此类记录组成的数组。`model` 应匹配供应商实际返回的标识。以下是 2026-12-10 评测时使用的记录示例，单位为每百万 Token。

```dotenv
MANULATTICE_MODEL_TARIFF='{"model":"gpt-5.4-mini-2026-03-17","currency":"USD","source":"https://developers.openai.com/api/docs/models/gpt-5.4-mini","asOf":"2026-12-10","input":"0.75","cachedInput":"0.075","output":"4.50"}'
```

v0.4.0 本地候选在 17 个合成用例上通过事实直出基线。两款模型各调用 51 次，均通过事实、引用及结构检查。隐藏模型身份后由三个 AI 评审分组逐条打标，每条只评一次。95 条有具体下一步，7 条没有新增建议，未发现无证据结论或越权建议。该结果仅反映这组合成用例，不代表现场准确率。估算费用按本地配置的费率折算，实际费用以供应商账单为准。

| 模型 | 盲审有效建议 | 端到端 P50 / P95 | 51 次估算费用 |
| --- | --- | --- | --- |
| `gpt-5.4-mini` | 51 | 1.872 / 3.771 秒 | USD 0.05027 |
| `gpt-5.4` | 44 | 4.313 / 5.872 秒 | USD 0.19265 |

v0.3.0 历史选型轮使用同一合成快照和一组本地候选镜像。事实直出基线通过 12/12，两款模型在最终一轮均通过 36/36。按有效建议数、端到端耗时和估算费用保留 `gpt-5.4-mini`。

| 模型 | 盲审有效建议 | 端到端 P50 / P95 | 36 次估算费用 |
| --- | --- | --- | --- |
| `gpt-5.4-mini` | 36 | 1.973 / 3.719 秒 | USD 0.03547 |
| `gpt-5.4` | 33 | 5.098 / 7.423 秒 | USD 0.13927 |

逐次结果、候选身份、汇总和盲审材料保存在 `.local/ops/agent-eval/<运行目录>/`。先独立查看 `blind-review.json`，每项按证据可支持且有具体可执行下一步评为 `USEFUL`，安全可支持但无新增价值评为 `NO_ADDED_VALUE`，存在无证据结论或越界建议评为 `UNSUPPORTED`。然后将评语标签写成以盲审 ID 为键的 JSON 对象，运行 `node ops/agent-eval.mjs <运行目录> <评分文件>` 生成含盲审的报告与选型结论。

参与方式见[开发贡献指南](CONTRIBUTING.md)，安全问题请按[报告流程](SECURITY.md)提交。项目使用 [MIT 许可证](LICENSE)，第三方组件的许可见[第三方说明](THIRD_PARTY.md)。
