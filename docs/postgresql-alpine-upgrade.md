# 将 ManuLattice 数据库迁移到 PostgreSQL Alpine

采用 PostgreSQL 18.7 Alpine 的 Compose 配置默认使用 `<项目名>_database_alpine`。v0.3.0 及之前的 Trixie 配置使用 `<项目名>_database`。新安装直接创建 Alpine 卷。已有实例从 Trixie 导出数据，再恢复到 Alpine 的空卷，以便在目标系统上重建索引。迁移期间保留旧卷、Compose 文件、镜像引用和私有配置。

## 导出

在旧版本的检出目录中操作，沿用原项目名、环境文件和 Compose 参数。停写期间关闭 Web、API、调查服务及其他写入方，只启动旧数据库服务。以下示例使用基础镜像配置，按原部署附加已有的覆盖文件。

```sh
docker compose -p manulattice -f compose.yaml -f compose.images.yaml stop
docker compose -p manulattice -f compose.yaml -f compose.images.yaml up -d --no-deps --wait db
docker compose -p manulattice -f compose.yaml -f compose.images.yaml exec -T db pg_dump -U manulattice_ops -d manulattice -Fc -f /tmp/manulattice-upgrade.dump
docker compose -p manulattice -f compose.yaml -f compose.images.yaml cp db:/tmp/manulattice-upgrade.dump /secure/backup/manulattice-upgrade.dump
docker compose -p manulattice -f compose.yaml -f compose.images.yaml stop db
```

将 `/secure/backup` 换成有访问限制的宿主目录。核对备份摘要，保留旧实例的数据库凭据。

## 恢复与切换

先在新检出中使用独立 Compose 项目名、空数据库卷和空闲 Web 端口验证恢复。配置数据库口令和目标应用镜像后，启动数据库并创建应用角色。最后启动整套服务，让 Flyway 检查恢复的数据库版本。

```sh
docker compose -p manulattice-restore -f compose.yaml -f compose.images.yaml up -d --wait db
docker compose -p manulattice-restore -f compose.yaml -f compose.images.yaml run --rm --no-deps db-init
docker compose -p manulattice-restore -f compose.yaml -f compose.images.yaml cp /secure/backup/manulattice-upgrade.dump db:/tmp/manulattice-upgrade.dump
docker compose -p manulattice-restore -f compose.yaml -f compose.images.yaml exec -T db pg_restore -U manulattice_ops -d manulattice --clean --if-exists --single-transaction --exit-on-error /tmp/manulattice-upgrade.dump
docker compose -p manulattice-restore -f compose.yaml -f compose.images.yaml up -d --wait
```

`--clean` 用于替换初始化任务预建的空 `app` schema，以上恢复命令仅用于新建的目标数据库。核对 Flyway、原账号登录、关键业务记录、文本排序和搜索后，正式切换使用已验收流程及新的空 Alpine 卷。应用镜像和可选 Agent 文件随目标版本配置。

需要回退时，停止写入 Alpine 实例，再用旧 Compose 配置和原 Trixie 卷启动旧版。切换后已产生新业务写入时，先按业务流程核对并保全新增数据。
