package io.manulattice.maintenance;

import io.manulattice.http.ApiException;
import io.manulattice.operations.BusinessData;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DeviceAvailability {
    private final JdbcTemplate jdbc;
    private final BusinessData data;

    DeviceAvailability(JdbcTemplate jdbc,BusinessData data) {
        this.jdbc=jdbc;
        this.data=data;
    }

    public void lock(UUID factory,UUID device) {
        data.require("SELECT id FROM device WHERE factory_id=? AND id=? FOR UPDATE",factory,device);
    }

    public void requireWorking(UUID factory,UUID device,OffsetDateTime now) {
        if(Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM device_downtime WHERE factory_id=? AND device_id=?
                  AND starts_at<=? AND (ends_at IS NULL OR ends_at>?))
                """,Boolean.class,factory,device,now,now))) {
            throw ApiException.conflict("DEVICE_DOWNTIME","设备停机期间无法开工或报工。");
        }
    }

    public void requireBookable(UUID factory,UUID device,OffsetDateTime start,OffsetDateTime end) {
        if(Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM device_downtime WHERE factory_id=? AND device_id=?
                  AND starts_at<? AND (ends_at IS NULL OR ends_at>?))
                """,Boolean.class,factory,device,end,start))) {
            throw ApiException.conflict("DEVICE_DOWNTIME","预约区间与设备停机重叠。");
        }
    }

    public List<Interval> intervals(UUID factory,UUID device,OffsetDateTime horizon) {
        return jdbc.query("""
                SELECT starts_at,coalesce(ends_at,?) FROM device_downtime WHERE factory_id=? AND device_id=?
                  AND (ends_at IS NULL OR ends_at>statement_timestamp()) AND starts_at<?
                """,(row,index)->new Interval(row.getObject(1,OffsetDateTime.class),row.getObject(2,OffsetDateTime.class)),
                horizon,factory,device,horizon);
    }

    public OffsetDateTime now() {
        return jdbc.queryForObject("SELECT statement_timestamp()",(row,index)->row.getObject(1,OffsetDateTime.class));
    }

    public record Interval(OffsetDateTime start,OffsetDateTime end) {}
}
