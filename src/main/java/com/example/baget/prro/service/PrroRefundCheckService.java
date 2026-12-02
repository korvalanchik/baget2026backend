package com.example.baget.prro.service;

import com.example.baget.prro.PrroAccessService;
import com.example.baget.prro.client.DpsPrroGrpcClient;
import com.example.baget.prro.config.PrroProperties;
import com.example.baget.prro.protocol.PrroCheckEnvelopeBuilder;
import com.example.baget.prro.protocol.PrroXmlDocumentBuilder;
import com.google.protobuf.ByteString;
import com.programika.rro.ws.chk.CheckRequest;
import com.programika.rro.ws.chk.CheckResponse;
import com.programika.rro.ws.chk.RroInfoResponse;
import com.programika.rro.ws.chk.StatusResponse;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/** Prepares return CHKs for refunds already recorded in the Baget customer ledger. */
@Service
@ConditionalOnProperty(prefix = "baget.prro", name = "enabled", havingValue = "true")
public class PrroRefundCheckService {
    private static final ZoneId UKRAINE = ZoneId.of("Europe/Kyiv");
    private static final DateTimeFormatter DPS_DATE_TIME = DateTimeFormatter.ofPattern("uuuuMMddHHmmss");

    private final PrroAccessService access;
    private final JdbcTemplate db;
    private final DpsPrroGrpcClient client;
    private final PrroProperties properties;
    private final PrroOperationService operations;
    private final PrroCheckEnvelopeBuilder envelopeBuilder;
    private final PrroXmlDocumentBuilder documentBuilder = new PrroXmlDocumentBuilder();

    public PrroRefundCheckService(PrroAccessService access, JdbcTemplate db, DpsPrroGrpcClient client,
            PrroProperties properties, PrroOperationService operations, PrroCheckEnvelopeBuilder envelopeBuilder) {
        this.access=Objects.requireNonNull(access); this.db=Objects.requireNonNull(db);
        this.client=Objects.requireNonNull(client); this.properties=Objects.requireNonNull(properties);
        this.operations=Objects.requireNonNull(operations); this.envelopeBuilder=Objects.requireNonNull(envelopeBuilder);
    }

    @Transactional
    public PreparationResult prepare(long refundTransactionId, PrepareRequest request, Authentication authentication) {
        var user=access.requireOperationalUser(authentication);
        access.requireBranchAccess(user,request.branchNo());
        RefundSource source=source(refundTransactionId);
        if(source.branchNo()!=request.branchNo()) throw conflict("Повернення належить іншій філії ПРРО.");
        if(!"FISCALIZED".equals(source.originalStatus()) || source.originalFiscalDocumentId()==null
                || source.originalFiscalDocumentId().isBlank())
            throw conflict("Початковий чек не має підтвердженого фіскального документа. Спочатку звірте початкове надходження.");

        Device device=findDevice(source.deviceId());
        if(!device.rroFn().equals(request.fiscalNumber().trim())) throw conflict("Фіскальний номер не відповідає ПРРО початкового надходження.");
        String signerKeyId=request.signerKeyId().trim();
        if(device.activeShiftKey()==null || device.activeShiftKey().isBlank()) throw conflict("Спочатку відкрийте зміну ПРРО.");
        if(!Objects.equals(device.activeSignerKeyId(),signerKeyId)) throw conflict("Повернення має бути підписане касиром активної зміни.");

        byte[] rroSignature=decodeSignature(request.rroSignatureBase64());
        CheckRequest signedRequest=CheckRequest.newBuilder().setRroFnSign(ByteString.copyFrom(rroSignature)).build();
        final RroInfoResponse info;
        final StatusResponse status;
        final CheckResponse lastCheck;
        try {
            info=client.getRroInfo(signedRequest); status=client.getRroStatus(signedRequest); lastCheck=client.getLastCheck(signedRequest);
        } catch(RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"Не вдалося перевірити ПРРО та останній документ у ДПС.",ex);
        }
        if(info.getStatus()!=RroInfoResponse.Status.OK || status.getStatus()!=StatusResponse.Status.OK)
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"ДПС не підтвердила стан ПРРО: "+safeMessage(status.getErrorMessage()));
        if(info.getStatusRro()!=1) throw conflict("ДПС не підтвердила активну реєстрацію ПРРО.");
        if(!info.getOpenShift() || !status.getOpenShift()) throw conflict("За даними ДПС зміна не відкрита.");
        if(!info.getOnline() || !status.getOnline()) throw conflict("Повернення потребує онлайн-з'єднання з ПРРО.");
        if(info.getOperatorsList().stream().noneMatch(op->signerKeyId.equalsIgnoreCase(op.getSerial())))
            throw conflict("Підписувача не знайдено серед операторів, зареєстрованих у ПРРО.");
        if(status.getLastSigner()!=null && !status.getLastSigner().isBlank()
                && !signerKeyId.equalsIgnoreCase(status.getLastSigner()))
            throw conflict("Підписувач у statusRro не збігається з касиром активної зміни.");
        if(lastCheck.getStatus()!=CheckResponse.Status.OK || lastCheck.getId()==null || lastCheck.getId().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"ДПС не повернула останній документ для hash chain: "+safeMessage(lastCheck.getErrorMessage()));

        String expectedPreviousId=db.query("SELECT fiscal_document_id FROM prro_operations WHERE device_id=? AND shift_key=? AND status='FISCALIZED' ORDER BY local_number DESC,id DESC LIMIT 1",
                rs->rs.next()?rs.getString(1):null,device.id(),device.activeShiftKey());
        if(!lastCheck.getId().equals(expectedPreviousId))
            throw conflict("lastChk не відповідає останньому локально фіскалізованому документу зміни. Потрібна звірка.");
        byte[] previousSigningInput=operations.getFiscalizedSigningInput(device.id(),lastCheck.getId());
        if(previousSigningInput==null || previousSigningInput.length==0)
            throw conflict("Не знайдено точні байти signing_input попереднього документа. Фіскалізацію зупинено.");

        String taxpayerNumber=info.getTins()==null?"":info.getTins().trim();
        if(taxpayerNumber.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"У відповіді infoRro відсутній TN.");

        String instrument=source.paymentInstrument();
        if((instrument==null || instrument.isBlank()) && request.paymentInstrument()!=null) instrument=request.paymentInstrument().trim();
        PaymentIdentity payment=paymentIdentity(source.accountKind(),instrument);
        String fingerprint=refundTransactionId+"|"+source.sourceTransactionId()+"|"+source.amount().toPlainString()
                +"|"+source.originalFiscalDocumentId()+"|"+source.cashAccountId()+"|"+payment.name();
        String requestHash=sha256(fingerprint.getBytes(StandardCharsets.UTF_8));

        PrroOperationService.Operation operation=operations.prepare(new PrroOperationService.PrepareOperation(
                device.id(),device.activeShiftKey(),"refund-"+refundTransactionId,requestHash,
                "REFUND",Long.toString(refundTransactionId),"CHK",authentication.getName(),signerKeyId));
        db.update("INSERT INTO prro_refund_operation_links(refund_transaction_id,operation_id,original_operation_id,original_fiscal_document_id,branch_no,cash_account_id,created_by) VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE refund_transaction_id=VALUES(refund_transaction_id)",
                refundTransactionId,operation.id(),source.originalOperationId(),source.originalFiscalDocumentId(),
                request.branchNo(),source.cashAccountId(),authentication.getName());
        var link=db.queryForList("SELECT operation_id,original_operation_id,original_fiscal_document_id FROM prro_refund_operation_links WHERE refund_transaction_id=?",refundTransactionId);
        if(link.size()!=1 || ((Number)link.get(0).get("operation_id")).longValue()!=operation.id()
                || ((Number)link.get(0).get("original_operation_id")).longValue()!=source.originalOperationId()
                || !source.originalFiscalDocumentId().equals(link.get(0).get("original_fiscal_document_id")))
            throw conflict("Повернення вже пов'язане з іншою PRRO-операцією або початковим чеком.");

        if(!"REFUND".equals(operation.sourceType()) || !Long.toString(refundTransactionId).equals(operation.sourceReference())
                || !"CHK".equals(operation.documentType())) throw conflict("PRRO-операція не відповідає поверненню.");
        if(!Objects.equals(operation.shiftKey(),device.activeShiftKey()) || !Objects.equals(operation.signerKeyId(),signerKeyId))
            throw conflict("Повернення прив'язане до іншої зміни або сертифіката касира.");
        if(operation.status()!=PrroOperationService.Status.PREPARED) throw conflict("Повернення вже перейшло у стан "+operation.status()+".");

        PrroOperationService.PreparedSigningInput saved=operations.getPreparedSigningInput(operation.id());
        if(saved!=null) return result(operation,device,saved);

        LocalDateTime timestamp=LocalDateTime.now(UKRAINE).withNano(0);
        long dpsDateTime=Long.parseLong(DPS_DATE_TIME.format(timestamp));
        var header=new PrroXmlDocumentBuilder.PacketHeader(device.rroFn(),taxpayerNumber,device.rroFn(),operation.id(),timestamp);
        BigDecimal amount=source.amount().setScale(2,java.math.RoundingMode.UNNECESSARY);
        var check=new PrroXmlDocumentBuilder.CheckDocument(header,PrroXmlDocumentBuilder.ReceiptType.RETURN,
                List.of(new PrroXmlDocumentBuilder.SaleItem(1,null,source.documentLabel(),amount,BigDecimal.ONE,null,properties.getTaxCode(),null)),
                List.of(new PrroXmlDocumentBuilder.Payment(2,payment.type(),payment.name(),amount)),
                new PrroXmlDocumentBuilder.ReceiptClosing(3,operation.localNumber(),amount,amount,null,
                        List.of(new PrroXmlDocumentBuilder.TaxBreakdown(properties.getTaxCode(),null,null,null,null,null,null))));
        byte[] signingInput=envelopeBuilder.build(documentBuilder.buildCheck(check),previousSigningInput);
        var stored=operations.storeSigningInput(operation.id(),signingInput,sha256(signingInput),sha256(previousSigningInput),dpsDateTime);
        return result(operation,device,stored);
    }

    @Transactional(readOnly=true)
    public OperationStatus status(long refundTransactionId,long branchNo,Authentication authentication) {
        var user=access.requireOperationalUser(authentication); access.requireBranchAccess(user,branchNo);
        RefundSource source=source(refundTransactionId);
        if(source.branchNo()!=branchNo) throw conflict("Повернення належить іншій філії ПРРО.");
        var ids=db.query("SELECT operation_id FROM prro_refund_operation_links WHERE refund_transaction_id=? AND branch_no=?",
                (rs,n)->rs.getLong(1),refundTransactionId,branchNo);
        if(ids.isEmpty()) return new OperationStatus(refundTransactionId,null,"NOT_PREPARED",null,"Чек повернення ще не підготовлено.");
        var operation=operations.get(ids.get(0));
        return new OperationStatus(refundTransactionId,operation.id(),operation.status().name(),operation.fiscalDocumentId(),operation.responseMessage());
    }

    @Transactional(readOnly=true)
    public List<RecentRefund> recent(long branchNo,Authentication authentication) {
        var user=access.requireOperationalUser(authentication); access.requireBranchAccess(user,branchNo);
        return db.query("SELECT fs.refund_transaction_id,p.order_no,p.client_product_id,ABS(refund.amount) AS amount,original.fiscal_document_id AS originalFiscalDocumentId,COALESCE(ret.status,'NOT_PREPARED') AS operationStatus FROM product_stop_financial_settlements fs JOIN customer_transactions refund ON refund.id=fs.refund_transaction_id JOIN order_products p ON p.id=fs.product_id JOIN customer_transactions source ON source.id=fs.source_transaction_id JOIN customer_transactions original_source ON original_source.id=CASE WHEN source.type='ADVANCE_ALLOCATION' THEN source.parent_transaction_id ELSE source.id END JOIN customer_payment_requests pr ON JSON_CONTAINS(pr.result,JSON_OBJECT('id',original_source.id,'type',original_source.type)) JOIN prro_payment_operation_links originalLink ON originalLink.payment_request_key=pr.request_key JOIN prro_operations original ON original.id=originalLink.operation_id JOIN prro_devices d ON d.id=original.device_id LEFT JOIN prro_refund_operation_links refundLink ON refundLink.refund_transaction_id=refund.id LEFT JOIN prro_operations ret ON ret.id=refundLink.operation_id WHERE fs.decision='REFUND' AND fs.requires_prro=1 AND fs.prro_status<>'FISCALIZED' AND d.branch_no=? ORDER BY fs.created_at DESC LIMIT 40",
                (rs,n)->new RecentRefund(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getBigDecimal(4),rs.getString(5),rs.getString(6)),branchNo);
    }

    private RefundSource source(long refundTransactionId) {
        var rows=db.query("SELECT refund.id AS refund_id,ABS(refund.amount) AS amount,refund.customer_id,d.branch_no AS branchNo,fs.source_transaction_id,fs.cash_account_id,a.kind AS account_kind,COALESCE(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(pr.payload,'$.paymentInstrument')),''),fs.payment_instrument,'') AS payment_instrument,po.id AS original_operation_id,po.device_id AS original_device_id,po.fiscal_document_id AS original_fiscal_document_id,po.status AS original_status,d.rro_fn,CASE WHEN original_source.type='ADVANCE' THEN 'Аванс клієнта' ELSE CONCAT('Виготовлення багетної рами (Замовлення №',p.order_no,', виріб №',(SELECT COUNT(*) FROM order_products x WHERE x.order_no=p.order_no AND x.active=1 AND x.id<=p.id),')') END AS document_label FROM product_stop_financial_settlements fs JOIN customer_transactions refund ON refund.id=fs.refund_transaction_id JOIN order_products p ON p.id=fs.product_id JOIN customer_transactions source ON source.id=fs.source_transaction_id JOIN customer_transactions original_source ON original_source.id=CASE WHEN source.type='ADVANCE_ALLOCATION' THEN source.parent_transaction_id ELSE source.id END JOIN cash_accounts a ON a.id=fs.cash_account_id LEFT JOIN invoices i ON i.id=fs.invoice_id JOIN customer_payment_requests pr ON JSON_CONTAINS(pr.result,JSON_OBJECT('id',original_source.id,'type',original_source.type)) JOIN prro_payment_operation_links pl ON pl.payment_request_key=pr.request_key JOIN prro_operations po ON po.id=pl.operation_id JOIN prro_devices d ON d.id=po.device_id WHERE refund.id=? AND fs.decision='REFUND' AND fs.requires_prro=1",
                (rs,n)->new RefundSource(rs.getLong("refund_id"),rs.getBigDecimal("amount"),rs.getLong("customer_id"),
                        rs.getLong("branchNo"),rs.getLong("source_transaction_id"),rs.getLong("cash_account_id"),
                        rs.getString("account_kind"),rs.getString("payment_instrument"),rs.getLong("original_operation_id"),
                        rs.getLong("original_device_id"),rs.getString("original_fiscal_document_id"),rs.getString("original_status"),rs.getString("rro_fn"),rs.getString("document_label")),refundTransactionId);
        if(rows.size()!=1) throw conflict("Не знайдено однозначного фіскалізованого початкового надходження для повернення.");
        return rows.get(0);
    }

    private Device findDevice(long deviceId) {
        var rows=db.query("SELECT id,rro_fn,active_shift_key,active_signer_key_id FROM prro_devices WHERE id=? AND enabled=TRUE",
                (rs,n)->new Device(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4)),deviceId);
        if(rows.size()!=1) throw conflict("ПРРО початкового надходження не знайдено або його вимкнено.");
        return rows.get(0);
    }
    private static PaymentIdentity paymentIdentity(String accountKind,String instrument) {
        if("BRANCH_CASH".equals(accountKind) || "CENTRAL_CASH".equals(accountKind))
            return new PaymentIdentity(PrroXmlDocumentBuilder.PaymentType.CASH,"Готівка");
        if(instrument==null || instrument.isBlank()) throw conflict("Для повернення з банківського рахунку визначте початковий засіб оплати.");
        String name=switch(instrument) {
            case "CARD_POS" -> "ЕПЗ";
            case "INTERNET_ACQUIRING" -> "інтернет-еквайринг";
            case "QR_TRANSFER" -> "переказ через QR-код";
            case "BANK_TRANSFER" -> throw conflict("IBAN-переказ не потребує чека повернення ПРРО.");
            default -> throw conflict("Невідомий початковий засіб оплати.");
        };
        return new PaymentIdentity(PrroXmlDocumentBuilder.PaymentType.OTHER,name);
    }
    private static PreparationResult result(PrroOperationService.Operation operation,Device device,PrroOperationService.PreparedSigningInput input) {
        return new PreparationResult(operation.id(),operation.shiftKey(),device.id(),device.rroFn(),operation.localNumber(),
                operation.signerKeyId(),operation.status().name(),input.dpsDateTime(),Base64.getEncoder().encodeToString(input.bytes()),
                input.sha256(),input.previousDocumentHash());
    }
    private static byte[] decodeSignature(String encoded) {
        try { byte[] bytes=Base64.getDecoder().decode(encoded); if(bytes.length==0 || bytes.length>64*1024) throw new IllegalArgumentException(); return bytes; }
        catch(IllegalArgumentException ex) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Підпис фіскального номера ПРРО має бути коректним Base64 до 64 КБ.",ex); }
    }
    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch(NoSuchAlgorithmException ex) { throw new IllegalStateException("SHA-256 is not available",ex); }
    }
    private static String safeMessage(String value) { if(value==null || value.isBlank()) return "Деталі відсутні."; return value.length()<=300?value:value.substring(0,300); }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }

    public record PrepareRequest(@Positive long branchNo,@NotBlank @Size(max=32) String fiscalNumber,
            @NotBlank @Size(max=100000) String rroSignatureBase64,@NotBlank @Size(max=128) String signerKeyId,
            @jakarta.validation.constraints.Pattern(regexp="CARD_POS|INTERNET_ACQUIRING|QR_TRANSFER|BANK_TRANSFER") String paymentInstrument) {}
    public record PreparationResult(long operationId,String shiftKey,long deviceId,String fiscalNumber,int localNumber,
            String signerKeyId,String status,long dateTime,String signingInputBase64,String signingInputSha256,String previousDocumentSha256) {}
    public record OperationStatus(long refundTransactionId,Long operationId,String status,String fiscalDocumentId,String message) {}
    public record RecentRefund(long refundTransactionId,long orderNo,String productName,BigDecimal amount,
            String originalFiscalDocumentId,String operationStatus) {}
    private record RefundSource(long refundTransactionId,BigDecimal amount,long customerId,long branchNo,
            long sourceTransactionId,long cashAccountId,String accountKind,String paymentInstrument,
            long originalOperationId,long deviceId,String originalFiscalDocumentId,String originalStatus,String rroFn,String documentLabel) {}
    private record Device(long id,String rroFn,String activeShiftKey,String activeSignerKeyId) {}
    private record PaymentIdentity(PrroXmlDocumentBuilder.PaymentType type,String name) {}
}
