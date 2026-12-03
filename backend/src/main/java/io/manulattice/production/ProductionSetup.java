package io.manulattice.production;

import static io.manulattice.identity.IdentityTypes.Role.*;
import static io.manulattice.operations.BusinessData.*;

import io.manulattice.http.ApiException;
import io.manulattice.identity.FactoryAuthorization;
import io.manulattice.operations.BusinessCommands;
import io.manulattice.operations.BusinessCommands.Receipt;
import io.manulattice.operations.BusinessData;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ProductionSetup {
    private final JdbcTemplate jdbc;
    private final FactoryAuthorization access;
    private final BusinessData data;
    private final BusinessCommands commands;

    ProductionSetup(JdbcTemplate jdbc, FactoryAuthorization access, BusinessData data, BusinessCommands commands) {
        this.jdbc = jdbc;
        this.access = access;
        this.data = data;
        this.commands = commands;
    }

    enum Catalog {
        customers("customer"), operations("operation_definition"), devices("device"),
        boms("bill_of_materials"), routes("process_route"), finalSpecs("final_spec"), processSpecs("process_spec");
        final String table;
        Catalog(String table) { this.table = table; }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Map<String,Object>> list(UUID factory, UUID actor, Catalog kind, int offset, int size,
                                         String query, UUID selected, UUID material, boolean published) {
        access.require(factory,actor,false,SALES,PLANNER,OPERATOR,WAREHOUSE,QUALITY_INSPECTOR,QUALITY_APPROVER,MAINTENANCE);
        return switch (kind) {
            case boms, routes, finalSpecs, processSpecs -> {
                String criteria = kind == Catalog.finalSpecs || kind == Catalog.processSpecs ? ",c.criteria" : "";
                yield jdbc.queryForList("""
                        SELECT c.id,c.material_id AS "materialId",m.code AS "materialCode",m.name AS "materialName",
                               c.revision,c.version,c.state%s
                        FROM %s c JOIN material m ON (c.factory_id,c.material_id)=(m.factory_id,m.id)
                        WHERE c.factory_id=? AND c.id=coalesce(?,c.id) AND c.material_id=coalesce(?,c.material_id)
                          AND (NOT ? OR c.state='PUBLISHED')
                          AND (strpos(lower(m.code),lower(?))>0 OR strpos(lower(m.name),lower(?))>0)
                        ORDER BY c.material_id,c.revision DESC,c.id LIMIT ? OFFSET ?
                        """.formatted(criteria,kind.table),factory,selected,material,published,query,query,size,offset);
            }
            default -> {
                if (material != null || published) throw ApiException.invalid("该目录不支持物料或发布状态筛选。");
                String columns = kind == Catalog.devices ? "id,code,name,enabled,version" : "id,code,name";
                yield jdbc.queryForList("SELECT "+columns+" FROM "+kind.table+"""
                         WHERE factory_id=? AND id=coalesce(?,id)
                           AND (strpos(lower(code),lower(?))>0 OR strpos(lower(name),lower(?))>0)
                         ORDER BY code,id LIMIT ? OFFSET ?
                        """,factory,selected,query,query,size,offset);
            }
        };
    }

    @Transactional
    public Receipt createNamed(UUID factory, UUID actor, Catalog kind, Named input, UUID request) {
        var scope = access.require(factory,actor,true,kind == Catalog.customers ? SALES : PLANNER);
        UUID id = UUID.randomUUID();
        if (jdbc.update("INSERT INTO "+kind.table+"(factory_id,id,code,name) VALUES (?,?,?,?) ON CONFLICT (factory_id,code) DO NOTHING",
                factory,id,input.code(),input.name().trim())==0) throw ApiException.conflict("MASTER_CODE_EXISTS","本厂已使用该编码。");
        return commands.audit(scope,"PRODUCTION_MASTER_CREATED",id,1,request,Map.of("kind",kind.name(),"code",input.code()));
    }

    @Transactional
    public Receipt saveDocument(UUID factory, UUID actor, Catalog kind, UUID target, SetupDocument input, UUID request) {
        var scope = access.require(factory,actor,true,PLANNER);
        UUID material = input.materialId();
        data.require("SELECT id FROM material WHERE factory_id=? AND id=? FOR UPDATE",factory,material);
        UUID id = target == null ? UUID.randomUUID() : target;
        if (target == null) {
            long revision = jdbc.queryForObject("SELECT coalesce(max(revision),0)+1 FROM "+kind.table+" WHERE factory_id=? AND material_id=?",
                    Long.class,factory,material);
            if (kind == Catalog.finalSpecs || kind == Catalog.processSpecs) {
                validateCriteria(input.criteria());
                jdbc.update("INSERT INTO "+kind.table+"(factory_id,id,material_id,revision,criteria,state) VALUES (?,?,?,?,?,'DRAFT')",
                        factory,id,material,revision,input.criteria().trim());
            } else {
                jdbc.update("INSERT INTO "+kind.table+"(factory_id,id,material_id,revision,state) VALUES (?,?,?,?,'DRAFT')",
                        factory,id,material,revision);
            }
        } else {
            if(input.version()==null||input.version()<1)throw ApiException.invalid("修改生产资料须提供当前版本。");
            var existing = data.require("SELECT * FROM "+kind.table+" WHERE factory_id=? AND id=? AND material_id=? FOR UPDATE",
                    factory,id,material);
            version(existing,input.version());
            state(existing,"DRAFT");
            jdbc.update("UPDATE "+kind.table+" SET version=version+1 WHERE factory_id=? AND id=?",factory,id);
        }
        switch (kind) {
            case boms -> {
                if (input.components() == null || input.components().isEmpty()) throw ApiException.invalid("BOM 需包含至少一种原料。");
                if (input.components().stream().map(Component::materialId).distinct().count()!=input.components().size()) {
                    throw ApiException.invalid("同一物料在一个 BOM 中只能出现一次。");
                }
                jdbc.update("DELETE FROM bom_component WHERE factory_id=? AND bom_id=?",factory,id);
                for (var part : input.components()) {
                    if (material.equals(part.materialId())) throw ApiException.invalid("成品不能作为同版 BOM 的投入。");
                    data.require("SELECT id FROM material WHERE factory_id=? AND id=?",factory,part.materialId());
                    jdbc.update("INSERT INTO bom_component(factory_id,bom_id,material_id,units) VALUES (?,?,?,?)",
                            factory,id,part.materialId(),quantity(part.units(),false));
                }
            }
            case routes -> {
                if (input.steps()==null || input.steps().isEmpty()) throw ApiException.invalid("路线需包含至少一道工序。");
                jdbc.update("DELETE FROM route_operation WHERE factory_id=? AND route_id=?",factory,id);
                int position = 0;
                for (var step : input.steps()) {
                    data.require("SELECT id FROM operation_definition WHERE factory_id=? AND id=?",factory,step.operationId());
                    if(step.processSpecId()!=null) {
                        data.require("SELECT id FROM process_spec WHERE factory_id=? AND id=? AND material_id=? AND state='PUBLISHED'",
                                factory,step.processSpecId(),material);
                    }
                    jdbc.update("""
                            INSERT INTO route_operation(factory_id,route_id,position,operation_id,setup_minutes,unit_minutes,process_spec_id)
                            VALUES (?,?,?,?,?,?,?)
                            """,factory,id,++position,step.operationId(),step.setupMinutes(),step.unitMinutes(),step.processSpecId());
                }
            }
            case finalSpecs,processSpecs -> {
                validateCriteria(input.criteria());
                if (target != null) jdbc.update("UPDATE "+kind.table+" SET criteria=? WHERE factory_id=? AND id=?",input.criteria().trim(),factory,id);
            }
            default -> throw new IllegalArgumentException("Unexpected production master");
        }
        return commands.audit(scope,"PRODUCTION_VERSION_SAVED",id,target==null?1:input.version()+1,request,Map.of("kind",kind.name()));
    }

    @Transactional
    public Receipt transition(UUID factory, UUID actor, Catalog kind, UUID id, boolean publish, long expected, UUID request) {
        var scope = access.require(factory,actor,true,PLANNER);
        UUID material = id(data.require("SELECT material_id FROM "+kind.table+" WHERE factory_id=? AND id=?",factory,id),"material_id");
        data.require("SELECT id FROM material WHERE factory_id=? AND id=? FOR UPDATE",factory,material);
        var row = data.require("SELECT * FROM "+kind.table+" WHERE factory_id=? AND id=? FOR UPDATE",factory,id);
        state(row,publish?"DRAFT":"PUBLISHED");
        version(row,expected);
        if (publish && Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM "+kind.table
                +" WHERE factory_id=? AND material_id=? AND state='PUBLISHED')",Boolean.class,factory,material))) {
            throw ApiException.conflict("VERSION_ALREADY_PUBLISHED","请先停用当前发布版本。");
        }
        if(publish && kind==Catalog.routes && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM route_operation o JOIN process_spec s
                  ON (o.factory_id,o.process_spec_id)=(s.factory_id,s.id)
                  WHERE o.factory_id=? AND o.route_id=? AND s.state<>'PUBLISHED')
                """,Boolean.class,factory,id))) {
            throw ApiException.conflict("PROCESS_SPEC_NOT_PUBLISHED","路线的过程检验规格须先发布。");
        }
        String state = publish ? "PUBLISHED" : "DISABLED";
        jdbc.update("UPDATE "+kind.table+" SET state=?,version=version+1 WHERE factory_id=? AND id=?",state,factory,id);
        return commands.audit(scope,"PRODUCTION_VERSION_"+state,id,expected+1,request,Map.of("kind",kind.name()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> detail(UUID factory, UUID actor, Catalog kind, UUID id) {
        access.require(factory,actor,false,PLANNER,SALES,MAINTENANCE);
        var item = data.require("SELECT * FROM "+kind.table+" WHERE factory_id=? AND id=?",factory,id);
        switch (kind) {
            case boms -> item.put("components",jdbc.queryForList("""
                    SELECT material_id AS "materialId",units::text FROM bom_component WHERE factory_id=? AND bom_id=? ORDER BY material_id
                    """,factory,id));
            case routes -> item.put("steps",jdbc.queryForList("""
                    SELECT operation_id AS "operationId",setup_minutes AS "setupMinutes",unit_minutes AS "unitMinutes",
                        process_spec_id AS "processSpecId"
                    FROM route_operation WHERE factory_id=? AND route_id=? ORDER BY position
                    """,factory,id));
            case devices -> {
                item.put("capabilities",jdbc.queryForList("""
                        SELECT operation_id FROM device_capability WHERE factory_id=? AND device_id=? ORDER BY operation_id
                        """,UUID.class,factory,id));
                item.put("shifts",jdbc.queryForList("""
                        SELECT weekday,start_time::text AS start,end_time::text AS end FROM device_shift
                        WHERE factory_id=? AND device_id=? ORDER BY weekday,start_time
                        """,factory,id));
            }
        }
        return item;
    }

    @Transactional
    public Receipt saveDevice(UUID factory, UUID actor, UUID target, DeviceInput input, UUID request) {
        var scope = access.require(factory,actor,true,PLANNER,MAINTENANCE);
        UUID device = target == null ? UUID.randomUUID() : target;
        var zone = zone(factory);
        var shifts = input.shifts().stream().map(shift->new Shift(shift.weekday(),LocalTime.parse(shift.start()),LocalTime.parse(shift.end())))
                .sorted(java.util.Comparator.comparingInt(Shift::weekday).thenComparing(Shift::start)).toList();
        if (target == null) {
            if (jdbc.update("INSERT INTO device(factory_id,id,code,name,enabled) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING",
                    factory,device,input.code(),input.name().trim(),input.enabled())==0) {
                throw ApiException.conflict("MASTER_CODE_EXISTS","本厂已使用该设备编码。");
            }
        } else {
            if(input.version()==null||input.version()<1)throw ApiException.invalid("修改设备须提供当前版本。");
            var row = data.require("SELECT code,version FROM device WHERE factory_id=? AND id=? FOR UPDATE",factory,device);
            version(row,input.version());
            if (!input.code().equals(row.get("code"))) throw ApiException.conflict("DEVICE_CODE_FIXED","设备编码在创建后固定。");
            var bookings = jdbc.queryForList("""
                    SELECT b.starts_at,b.ends_at,s.operation_id FROM device_booking b JOIN execution_step s
                        ON (b.factory_id,b.step_id)=(s.factory_id,s.id)
                    WHERE b.factory_id=? AND b.device_id=? AND b.active AND b.ends_at>statement_timestamp() AND s.state='PLANNED'
                    """,factory,device);
            for (var booking : bookings) {
                var start = ((java.sql.Timestamp) booking.get("starts_at")).toInstant().atZone(zone).toOffsetDateTime();
                var end = ((java.sql.Timestamp) booking.get("ends_at")).toInstant().atZone(zone).toOffsetDateTime();
                if (!input.enabled() || !input.capabilities().contains(id(booking,"operation_id"))
                        || shifts.stream().noneMatch(shift -> contains(shift,start,end,zone))) {
                    throw ApiException.conflict("DEVICE_HAS_BOOKINGS","变更会影响现有预约，请先撤销或改排。");
                }
            }
            if (!input.enabled() && Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM execution_step WHERE factory_id=? AND actual_device_id=? AND state='RUNNING')
                    """,Boolean.class,factory,device))) throw ApiException.conflict("DEVICE_RUNNING","设备仍有正在执行的工序。");
            jdbc.update("UPDATE device SET name=?,enabled=?,version=version+1 WHERE factory_id=? AND id=?",
                    input.name().trim(),input.enabled(),factory,device);
            jdbc.update("DELETE FROM device_capability WHERE factory_id=? AND device_id=?",factory,device);
            jdbc.update("DELETE FROM device_shift WHERE factory_id=? AND device_id=?",factory,device);
        }
        for (UUID operation : input.capabilities().stream().distinct().toList()) {
            data.require("SELECT id FROM operation_definition WHERE factory_id=? AND id=?",factory,operation);
            jdbc.update("INSERT INTO device_capability(factory_id,device_id,operation_id) VALUES (?,?,?)",factory,device,operation);
        }
        Shift previous = null;
        for (Shift shift : shifts) {
            if (!shift.end().isAfter(shift.start()) || (previous!=null && previous.weekday()==shift.weekday() && shift.start().isBefore(previous.end()))) {
                throw ApiException.invalid("班次须在同一天且不能重叠。");
            }
            jdbc.update("INSERT INTO device_shift(factory_id,device_id,weekday,start_time,end_time) VALUES (?,?,?,?,?)",
                    factory,device,shift.weekday(),shift.start(),shift.end());
            previous = shift;
        }
        return commands.audit(scope,"DEVICE_SAVED",device,target==null?1:input.version()+1,request,Map.of("enabled",input.enabled()));
    }

    ZoneId zone(UUID factory) {
        return ZoneId.of(jdbc.queryForObject("SELECT time_zone FROM factory WHERE id=?",String.class,factory));
    }

    static boolean contains(Shift shift, OffsetDateTime start, OffsetDateTime end, ZoneId zone) {
        var local = start.atZoneSameInstant(zone);
        var date = local.toLocalDate();
        if (date.getDayOfWeek().getValue()!=shift.weekday()) return false;
        return !start.toInstant().isBefore(date.atTime(shift.start()).atZone(zone).toInstant())
                && !end.toInstant().isAfter(date.atTime(shift.end()).atZone(zone).toInstant());
    }

    private static void validateCriteria(String criteria) {
        if (criteria == null || criteria.isBlank()) throw ApiException.invalid("请输入终检规格。");
    }

    record Named(@NotBlank @Pattern(regexp="[A-Z0-9][A-Z0-9_.-]{0,31}") String code,@NotBlank @Size(max=100) String name) {}
    record Component(@NotNull UUID materialId,@NotNull @Size(max=19) String units) {}
    record RouteStep(@NotNull UUID operationId,@Min(0) @Max(1440) int setupMinutes,@Min(1) @Max(1440) int unitMinutes,
                     UUID processSpecId) {}
    record SetupDocument(@NotNull UUID materialId,@Min(0) Long version,@Size(max=100) List<@NotNull @Valid Component> components,
                         @Size(max=20) List<@NotNull @Valid RouteStep> steps,@Size(max=2000) String criteria) {}
    record Shift(int weekday,LocalTime start,LocalTime end) {}
    private static final String LOCAL_TIME = "(?:[01][0-9]|2[0-3]):[0-5][0-9](?::[0-5][0-9])?";
    record ShiftInput(@Min(1) @Max(7) int weekday,@NotNull @Pattern(regexp=LOCAL_TIME) String start,
                      @NotNull @Pattern(regexp=LOCAL_TIME) String end) {}
    record DeviceInput(@NotBlank @Pattern(regexp="[A-Z0-9][A-Z0-9_.-]{0,31}") String code,@NotBlank @Size(max=100) String name,
                       @Min(0) Long version,@NotNull Boolean enabled,@NotEmpty @Size(max=20) List<@NotNull UUID> capabilities,
                       @NotEmpty @Size(max=21) List<@NotNull @Valid ShiftInput> shifts) {}
}
