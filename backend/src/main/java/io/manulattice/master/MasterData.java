package io.manulattice.master;

import static io.manulattice.identity.IdentityTypes.Role.*;
import static io.manulattice.operations.BusinessData.*;

import io.manulattice.http.ApiException;
import io.manulattice.identity.FactoryAuthorization;
import io.manulattice.operations.BusinessCommands;
import io.manulattice.operations.BusinessCommands.Receipt;
import io.manulattice.operations.BusinessData;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class MasterData {
    private final JdbcTemplate jdbc;
    private final FactoryAuthorization access;
    private final BusinessData data;
    private final BusinessCommands commands;

    MasterData(JdbcTemplate jdbc, FactoryAuthorization access, BusinessData data, BusinessCommands commands) {
        this.jdbc = jdbc; this.access = access; this.data = data; this.commands = commands;
    }

    enum Catalog {
        materials("material"), warehouses("stock_warehouse"), locations("stock_location"), suppliers("supplier");
        private final String table;

        Catalog(String table) {
            this.table = table;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Map<String, Object>> list(UUID factory, UUID actor, Catalog catalog, int offset, int size, String query, UUID selected) {
        access.require(factory, actor, false, PURCHASER, PURCHASE_APPROVER, WAREHOUSE, PLANNER,
                QUALITY_INSPECTOR, QUALITY_APPROVER, INVENTORY_APPROVER, SALES, OPERATOR);
        String columns = switch (catalog) {
            case materials -> "id, code, name, unit";
            case locations -> "id, code, name, warehouse_id AS \"warehouseId\"";
            default -> "id, code, name";
        };
        return jdbc.queryForList("SELECT " + columns + " FROM " + catalog.table + """
                 WHERE factory_id = ? AND id = coalesce(?, id)
                   AND (strpos(lower(code), lower(?)) > 0 OR strpos(lower(name), lower(?)) > 0)
                 ORDER BY code, id LIMIT ? OFFSET ?
                """, factory, selected, query, query, size, offset);
    }

    @Transactional
    public Receipt save(UUID factory, UUID actor, Catalog catalog, UUID target, MasterController.CatalogEntry input, UUID request) {
        var scope = access.require(factory, actor, true, PURCHASER);
        if ((catalog == Catalog.materials) != (input.unit() != null && !input.unit().isBlank())) {
            throw ApiException.invalid("物料需要基础单位。");
        }
        if ((catalog == Catalog.locations) != (input.warehouseId() != null)) {
            throw ApiException.invalid("库位需要关联本厂仓库。");
        }
        if (catalog == Catalog.locations) {
            data.require("SELECT id FROM stock_warehouse WHERE factory_id=? AND id=?", factory, input.warehouseId());
        }
        UUID entry = target == null ? UUID.randomUUID() : target;
        String code = input.code().trim();
        String name = input.name().trim();
        if (target == null) {
            int rows = switch (catalog) {
                case materials -> jdbc.update("""
                        INSERT INTO material(factory_id,id,code,name,unit) VALUES (?,?,?,?,?)
                        ON CONFLICT (factory_id,code) DO NOTHING
                        """, factory, entry, code, name, input.unit().trim());
                case locations -> jdbc.update("""
                        INSERT INTO stock_location(factory_id,id,code,name,warehouse_id) VALUES (?,?,?,?,?)
                        ON CONFLICT (factory_id,code) DO NOTHING
                        """, factory, entry, code, name, input.warehouseId());
                default -> jdbc.update("INSERT INTO " + catalog.table + "(factory_id,id,code,name) VALUES (?,?,?,?) ON CONFLICT (factory_id,code) DO NOTHING",
                        factory, entry, code, name);
            };
            if (rows == 0) throw ApiException.conflict("MASTER_CODE_EXISTS", "本厂已存在该编码。");
        } else {
            var previous = data.require("SELECT * FROM " + catalog.table + " WHERE factory_id = ? AND id = ? FOR UPDATE",
                    factory, target);
            if (!code.equals(previous.get("code"))
                    || (catalog == Catalog.materials && !input.unit().trim().equals(previous.get("unit")))
                    || (catalog == Catalog.locations && !input.warehouseId().equals(previous.get("warehouse_id")))) {
                throw ApiException.conflict("MASTER_IDENTITY_FIXED", "编码、基础单位和库位所属仓库在创建后固定。");
            }
            jdbc.update("UPDATE " + catalog.table + " SET name = ? WHERE factory_id = ? AND id = ?", name, factory, target);
        }
        return commands.audit(scope, target == null ? "MASTER_CREATED" : "MASTER_RENAMED", entry, 1, request,
                Map.of("catalog", catalog.name(), "code", code, "name", name));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Map<String, Object>> specs(UUID factory, UUID actor, int offset, int size) {
        access.require(factory, actor, false, PURCHASER, QUALITY_INSPECTOR, QUALITY_APPROVER);
        return jdbc.queryForList("""
                SELECT s.id, s.material_id AS "materialId", m.code AS "materialCode", s.revision, s.version, s.state, s.criteria
                FROM inspection_spec s JOIN material m ON (s.factory_id,s.material_id)=(m.factory_id,m.id)
                WHERE s.factory_id=? ORDER BY m.code, s.revision DESC LIMIT ? OFFSET ?
                """, factory, size, offset);
    }

    @Transactional
    public Receipt createSpec(UUID factory, UUID actor, MasterController.SpecEntry input, UUID request) {
        var scope = access.require(factory, actor, true, PURCHASER);
        data.require("SELECT id FROM material WHERE factory_id=? AND id=? FOR UPDATE", factory, input.materialId());
        long revision = jdbc.queryForObject("""
                SELECT coalesce(max(revision),0)+1 FROM inspection_spec WHERE factory_id=? AND material_id=?
                """, Long.class, factory, input.materialId());
        UUID spec = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO inspection_spec(factory_id,id,material_id,revision,criteria,state) VALUES (?,?,?,?,?,'DRAFT')
                """, factory, spec, input.materialId(), revision, input.criteria().trim());
        return commands.audit(scope, "SPEC_CREATED", spec, 1, request, Map.of("revision", revision));
    }

    @Transactional
    public Receipt changeSpec(UUID factory, UUID actor, UUID spec, long expected, String operation, String criteria, UUID request) {
        var scope = access.require(factory, actor, true, PURCHASER);
        UUID material = id(data.require("SELECT material_id FROM inspection_spec WHERE factory_id=? AND id=?", factory, spec),
                "material_id");
        data.require("SELECT id FROM material WHERE factory_id=? AND id=? FOR UPDATE", factory, material);
        var previous = data.require("SELECT state, version FROM inspection_spec WHERE factory_id=? AND id=? FOR UPDATE", factory, spec);
        version(previous, expected);
        String result = switch (operation) {
            case "edit" -> { state(previous, "DRAFT"); yield "DRAFT"; }
            case "publish" -> {
                state(previous, "DRAFT");
                if (Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM inspection_spec WHERE factory_id=? AND material_id=? AND state='PUBLISHED')
                        """, Boolean.class, factory, material))) {
                    throw ApiException.conflict("SPEC_ALREADY_PUBLISHED", "请先停用当前已发布规格。");
                }
                yield "PUBLISHED";
            }
            case "disable" -> { state(previous, "PUBLISHED"); yield "DISABLED"; }
            default -> throw new IllegalArgumentException("Unsupported specification command");
        };
        jdbc.update("""
                UPDATE inspection_spec SET state=?, criteria=coalesce(?,criteria), version=version+1 WHERE factory_id=? AND id=?
                """, result, criteria, factory, spec);
        return commands.audit(scope, "SPEC_" + operation.toUpperCase(java.util.Locale.ROOT), spec, expected+1, request,
                Map.of("state", result));
    }
}
