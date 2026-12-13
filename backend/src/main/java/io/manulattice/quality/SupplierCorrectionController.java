package io.manulattice.quality;

import static io.manulattice.identity.IdentityTypes.Role.*;
import static io.manulattice.operations.BusinessData.*;

import io.manulattice.http.ApiError;
import io.manulattice.http.ApiException;
import io.manulattice.identity.FactoryAuthorization;
import io.manulattice.identity.FactoryAuthorization.Scope;
import io.manulattice.operations.BusinessCommands;
import io.manulattice.operations.BusinessData;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/factories/{factory}/supplier-corrections")
public class SupplierCorrectionController {
    private static final long MAX_FILE=5L*1024*1024;
    private static final byte[] PDF_HEADER="%PDF-".getBytes(StandardCharsets.US_ASCII);
    private final JdbcTemplate jdbc;
    private final BusinessData data;
    private final FactoryAuthorization access;
    private final BusinessCommands commands;

    SupplierCorrectionController(JdbcTemplate jdbc,BusinessData data,FactoryAuthorization access,BusinessCommands commands) {
        this.jdbc=jdbc;this.data=data;this.access=access;this.commands=commands;
    }

    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object list(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                       @RequestParam(defaultValue="0") @Min(0) int offset) {
        var scope=access.require(factory,UUID.fromString(actor),false,QUALITY_INSPECTOR,QUALITY_APPROVER,SUPPLIER);
        return jdbc.queryForList("""
                SELECT id,title,state,version FROM supplier_correction
                WHERE factory_id=? AND (?::uuid IS NULL OR (supplier_id=? AND state<>'DRAFT'))
                ORDER BY (state='CLOSED'),title,id LIMIT 100 OFFSET ?
                """,factory,scope.supplier(),scope.supplier(),offset);
    }

    @GetMapping("/lots")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object lots(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                       @RequestParam(defaultValue="0") @Min(0) int offset,
                       @RequestParam(defaultValue="20") @Min(1) @Max(100) int size,
                       @RequestParam(required=false) UUID id,@RequestParam(defaultValue="") @Size(max=100) String q) {
        access.require(factory,UUID.fromString(actor),false,QUALITY_INSPECTOR);
        return jdbc.queryForList("""
                SELECT l.id,l.number AS code,concat_ws(' · ',m.code,r.supplier_lot) AS name
                FROM stock_lot l JOIN goods_receipt_line r ON (l.factory_id,l.receipt_line_id)=(r.factory_id,r.id)
                JOIN material m ON (m.factory_id,m.id)=(l.factory_id,l.material_id)
                WHERE l.factory_id=? AND l.id=coalesce(?,l.id)
                  AND (strpos(lower(l.number),lower(?))>0 OR strpos(lower(m.code),lower(?))>0 OR strpos(lower(r.supplier_lot),lower(?))>0)
                ORDER BY l.number DESC,l.id LIMIT ? OFFSET ?
                """,factory,id,q,q,q,size,offset);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object detail(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id) {
        var scope=access.require(factory,UUID.fromString(actor),false,QUALITY_INSPECTOR,QUALITY_APPROVER,SUPPLIER);
        checkVisible(scope,id,false);
        var result=data.require("""
                SELECT id,title,problem,state,reply,review,version FROM supplier_correction WHERE factory_id=? AND id=?
                """,factory,id);
        if(scope.supplier()==null) result.putAll(data.require("""
                SELECT lot_id AS "lotId",supplier_id AS "supplierId",disposition_id AS "dispositionId"
                FROM supplier_correction WHERE factory_id=? AND id=?
                """,factory,id));
        if(scope.roles().contains(QUALITY_APPROVER) && "AWAITING_REVIEW".equals(result.get("state"))) {
            result.put("approvedDispositions",jdbc.queryForList("""
                    SELECT d.id,l.number,d.kind,d.quantity::text,d.reason FROM lot_disposition d
                    JOIN stock_lot l ON (l.factory_id,l.id)=(d.factory_id,d.lot_id)
                    WHERE d.factory_id=? AND d.lot_id=? AND d.state='APPROVED' ORDER BY d.decided_at DESC,d.id
                    """,factory,result.get("lotId")));
        }
        result.put("attachments",jdbc.queryForList("""
                SELECT id,name,content_type AS "contentType",size_bytes AS "size",sha256
                FROM correction_attachment WHERE factory_id=? AND correction_id=? AND (? OR share_with_supplier) ORDER BY name,id
                """,factory,id,scope.supplier()==null));
        return result;
    }

    @PostMapping
    @Transactional
    public Object create(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                         @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody NewCorrection input,
                         HttpServletRequest request) {
        var scope=access.require(factory,UUID.fromString(actor),true,QUALITY_INSPECTOR);
        return commands.once(scope,"create-supplier-correction",key,input,()->{
            var source=data.require("""
                    SELECT p.supplier_id FROM stock_lot l JOIN goods_receipt_line r ON (l.factory_id,l.receipt_line_id)=(r.factory_id,r.id)
                    JOIN purchase_order p ON (r.factory_id,r.order_id)=(p.factory_id,p.id) WHERE l.factory_id=? AND l.id=?
                    """,factory,input.lotId());
            UUID id=UUID.randomUUID();
            jdbc.update("INSERT INTO supplier_correction(factory_id,id,supplier_id,lot_id,title,problem) VALUES (?,?,?,?,?,?)",
                    factory,id,id(source,"supplier_id"),input.lotId(),input.title().trim(),input.problem().trim());
            return commands.audit(scope,"CORRECTION_CREATED",id,1,ApiError.requestId(request),Map.of("lotId",input.lotId()));
        });
    }

    @PostMapping("/{id}/{action:publish|submit|close|return}")
    @Transactional
    public Object transition(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                             @PathVariable String action,@RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody Change input,
                             HttpServletRequest request) {
        var account=UUID.fromString(actor);
        var scope=switch(action) {
            case "publish" -> access.require(factory,account,true,QUALITY_INSPECTOR);
            case "submit" -> access.require(factory,account,true,SUPPLIER);
            default -> access.require(factory,account,true,QUALITY_APPROVER);
        };
        boolean publish=action.equals("publish");
        boolean supplier=action.equals("submit");
        boolean close=action.equals("close");
        if(!publish&&(input.text()==null||input.text().isBlank())) throw ApiException.invalid("请填写整改或复核说明。");
        if(close&&input.dispositionId()==null) throw ApiException.invalid("结案须关联已审核的处置或复检。");
        return commands.once(scope,"supplier-correction-"+action,key,List.of(id,input),()->{
            var row=checkVisible(scope,id,true);
            version(row,input.version());
            state(row,publish?"DRAFT":supplier?"AWAITING_SUPPLIER":"AWAITING_REVIEW");
            if(close) data.require("""
                    SELECT id FROM lot_disposition WHERE factory_id=? AND id=? AND lot_id=? AND state='APPROVED'
                    """,factory,input.dispositionId(),id(row,"lot_id"));
            String next=close?"CLOSED":supplier?"AWAITING_REVIEW":"AWAITING_SUPPLIER";
            String content=publish?null:input.text().trim();
            jdbc.update("""
                    UPDATE supplier_correction SET state=?,version=version+1,
                        reply=CASE WHEN ? THEN ? ELSE reply END,
                        review=CASE WHEN ? THEN ? ELSE review END,disposition_id=coalesce(?,disposition_id)
                    WHERE factory_id=? AND id=?
                    """,next,supplier,supplier?content:null,!publish&&!supplier,(!publish&&!supplier)?content:null,
                    close?input.dispositionId():null,factory,id);
            return commands.audit(scope,"SUPPLIER_CORRECTION_"+action.toUpperCase(java.util.Locale.ROOT),id,input.version()+1,
                    ApiError.requestId(request),Map.of("state",next));
        });
    }

    @PostMapping(path="/{id}/attachments",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public Object upload(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                         @RequestHeader("Idempotency-Key") UUID key,@RequestParam @Min(1) long version,
                         @RequestParam(defaultValue="true") boolean share,@RequestParam(defaultValue="false") boolean allowModel,
                         @RequestParam MultipartFile file,HttpServletRequest request) throws IOException {
        var scope=access.require(factory,UUID.fromString(actor),true,QUALITY_INSPECTOR,SUPPLIER);
        if(file.isEmpty()||file.getSize()>MAX_FILE) throw ApiException.invalid("附件大小须在 1 字节到 5 MiB 之间。");
        String name=safeName(file.getOriginalFilename());
        byte[] bytes=file.getBytes();
        String contentType=contentType(name,bytes);
        boolean external=scope.supplier()!=null;
        if(allowModel&&(external||!contentType.equals("text/plain"))) throw ApiException.invalid("仅内部质量岗可授权 TXT 用于模型调查。");
        boolean shared=external||share;
        String sha=digest(bytes);
        return commands.once(scope,"upload-correction-attachment",key,List.of(id,version,name,sha,shared,allowModel),()->{
            var row=checkVisible(scope,id,true);
            version(row,version);
            if(external) state(row,"AWAITING_SUPPLIER");
            else if("CLOSED".equals(row.get("state"))) throw ApiException.conflict("STATE_CONFLICT","已结案的整改不能补传附件。");
            if(jdbc.queryForObject("SELECT count(*) FROM correction_attachment WHERE factory_id=? AND correction_id=?",
                    Long.class,factory,id)>=10) throw ApiException.conflict("ATTACHMENT_LIMIT","每项整改最多上传 10 份附件。");
            UUID attachment=UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO correction_attachment(factory_id,id,correction_id,name,content_type,size_bytes,sha256,share_with_supplier,created_by,allow_model)
                    VALUES (?,?,?,?,?,?,?,?,?,?)
                    """,factory,attachment,id,name,contentType,bytes.length,sha,shared,scope.actor(),allowModel);
            jdbc.update("INSERT INTO correction_attachment_payload(factory_id,attachment_id,content) VALUES (?,?,?)",factory,attachment,bytes);
            jdbc.update("UPDATE supplier_correction SET version=version+1 WHERE factory_id=? AND id=?",factory,id);
            return commands.audit(scope,"CORRECTION_ATTACHMENT_ADDED",attachment,1,ApiError.requestId(request),
                    Map.of("correctionId",id,"correctionVersion",version+1,"sha256",sha));
        });
    }

    @GetMapping("/{id}/attachments/{attachment}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                                           @PathVariable UUID id,@PathVariable UUID attachment) {
        var scope=access.require(factory,UUID.fromString(actor),false,QUALITY_INSPECTOR,QUALITY_APPROVER,SUPPLIER);
        checkVisible(scope,id,false);
        var row=data.require("""
                SELECT a.name,a.content_type,p.content FROM correction_attachment a JOIN correction_attachment_payload p
                  ON (a.factory_id,a.id)=(p.factory_id,p.attachment_id)
                WHERE a.factory_id=? AND a.correction_id=? AND a.id=? AND (? OR a.share_with_supplier)
                """,factory,id,attachment,scope.supplier()==null);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String)row.get("content_type")))
                .headers(headers->headers.setContentDisposition(ContentDisposition.attachment()
                        .filename((String)row.get("name"),StandardCharsets.UTF_8).build()))
                .header("X-Content-Type-Options","nosniff").header("Cache-Control","no-store").body((byte[])row.get("content"));
    }

    private Map<String,Object> checkVisible(Scope scope,UUID id,boolean locked) {
        return data.require("""
                SELECT * FROM supplier_correction WHERE factory_id=? AND id=? AND
                    (?::uuid IS NULL OR (supplier_id=? AND state<>'DRAFT'))
                """+(locked?" FOR UPDATE":""),scope.factory(),id,scope.supplier(),scope.supplier());
    }

    private static String safeName(String original) {
        if(original==null) throw ApiException.invalid("缺少附件文件名。");
        String clean=original.replace('\\','/');
        clean=clean.substring(clean.lastIndexOf('/')+1).replaceAll("[\\p{Cntrl}\\p{Cf}]", "").trim();
        if(clean.isBlank()||clean.length()>120) throw ApiException.invalid("附件文件名无效或超过 120 字。");
        return clean;
    }

    private static String contentType(String filename,byte[] content) {
        String lower=filename.toLowerCase(java.util.Locale.ROOT);
        if(lower.endsWith(".pdf")&&content.length>PDF_HEADER.length
                &&Arrays.equals(content,0,PDF_HEADER.length,PDF_HEADER,0,PDF_HEADER.length)) return "application/pdf";
        if(lower.endsWith(".txt")) {
            try {
                var decoded=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content));
                if(decoded.toString().codePoints().noneMatch(c->Character.isISOControl(c)&&c!='\r'&&c!='\n'&&c!='\t')) return "text/plain";
            } catch(CharacterCodingException error) {
                throw ApiException.invalid("TXT 附件须为有效 UTF-8 文本。");
            }
        }
        throw ApiException.invalid("仅接受 UTF-8 TXT 或 PDF 附件。");
    }

    private static String digest(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch(NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable",error);
        }
    }

    record NewCorrection(@NotNull UUID lotId,@NotBlank @Size(max=100) String title,@NotBlank @Size(max=2000) String problem) {}
    record Change(@Min(1) long version,@Size(max=2000) String text,UUID dispositionId) {}
}
