package com.resume.procurement;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.util.*;

@RestController @RequestMapping("/api")
class ProcurementController {
    final JdbcTemplate db;
    ProcurementController(JdbcTemplate db) { this.db = db; }
    String me() { return SecurityContextHolder.getContext().getAuthentication().getName(); }
    boolean role(String r) { return SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_" + r)); }
    long uid() { return db.queryForObject("select id from app_user where username=? and enabled=1", Long.class, me()); }
    long departmentId() { return db.queryForObject("select department_id from app_user where id=?", Long.class, uid()); }
    void require(String... roles) { for (String r : roles) if (role(r)) return; throw ApiException.forbidden("无此操作权限"); }
    void ensure(boolean condition, String message) { if (!condition) throw ApiException.bad(message); }
    boolean exists(String sql, Object... args) { return db.queryForObject(sql, Integer.class, args) > 0; }

    record Item(Long productId, Integer quantity, BigDecimal budgetUnitPrice, String purpose) {}
    record RequestIn(String purpose, String expectedDate, String urgency, String remark, List<Item> items) {}
    record Decision(String comment) {}
    record Quote(Long supplierId, BigDecimal totalAmount, Integer deliveryDays, String remark, String selectionReason) {}
    record ReceiptIn(String opinion, List<ReceiptLine> items) {}
    record ReceiptLine(Long orderItemId, Integer receivedQuantity, Integer qualifiedQuantity, Integer unqualifiedQuantity) {}

    @GetMapping("/health") Api<?> health() { return Api.ok(Map.of("status", "UP", "database", db.queryForObject("select 1", Integer.class))); }
    @GetMapping("/me") Api<?> profile() { return Api.ok(db.queryForMap("select u.id,u.username,u.display_name,d.name department from app_user u left join department d on d.id=u.department_id where u.username=?", me())); }

    @GetMapping("/requests") Api<?> requests() {
        String sql = "select p.*,u.display_name applicant,d.name department from purchase_request p join app_user u on u.id=p.applicant_id join department d on d.id=p.department_id where p.deleted=0";
        List<Object> args = new ArrayList<>();
        if (!(role("SYSTEM_ADMIN") || role("PROCUREMENT_STAFF") || role("PROCUREMENT_MANAGER") || role("WAREHOUSE") || role("FINANCE"))) {
            if (role("DEPARTMENT_MANAGER")) { sql += " and p.department_id=?"; args.add(departmentId()); }
            else { sql += " and p.applicant_id=?"; args.add(uid()); }
        }
        return Api.ok(db.queryForList(sql + " order by p.id desc", args.toArray()));
    }

    @GetMapping("/requests/{id}") Api<?> request(@PathVariable long id) {
        var list = db.queryForList("select p.*,u.display_name applicant,d.name department from purchase_request p join app_user u on u.id=p.applicant_id join department d on d.id=p.department_id where p.id=?", id);
        if (list.isEmpty()) throw ApiException.notFound("采购申请不存在");
        Map<String,Object> result = new LinkedHashMap<>(list.get(0));
        result.put("items", db.queryForList("select i.*,p.name product_name,p.unit from purchase_request_item i join product p on p.id=i.product_id where i.request_id=?", id));
        result.put("approvals", db.queryForList("select a.*,u.display_name approver from approval_record a join app_user u on u.id=a.approver_id where a.request_id=? order by a.id", id));
        result.put("quotations", db.queryForList("select q.*,s.name supplier from quotation q join supplier s on s.id=q.supplier_id where q.request_id=? order by q.id", id));
        return Api.ok(result);
    }

    @PostMapping("/requests") @Transactional Api<?> create(@RequestBody RequestIn input) {
        require("EMPLOYEE", "SYSTEM_ADMIN");
        ensure(input.purpose() != null && !input.purpose().isBlank(), "采购用途不能为空");
        ensure(input.items() != null && !input.items().isEmpty(), "至少添加一条明细");
        BigDecimal total = BigDecimal.ZERO;
        for (Item item : input.items()) {
            ensure(item.productId() != null && exists("select count(*) from product where id=? and enabled=1 and deleted=0", item.productId()), "商品不存在或已禁用");
            ensure(item.quantity() != null && item.quantity() > 0, "采购数量必须大于零");
            ensure(item.budgetUnitPrice() != null && item.budgetUnitPrice().compareTo(BigDecimal.ZERO) > 0, "预算单价必须大于零");
            total = total.add(item.budgetUnitPrice().multiply(BigDecimal.valueOf(item.quantity())));
        }
        String no = "PR" + System.currentTimeMillis();
        db.update("insert into purchase_request(request_no,applicant_id,department_id,purpose,expected_date,budget,urgency,status,remark) values(?,?,?,?,?,?,?,'DRAFT',?)", no, uid(), departmentId(), input.purpose(), input.expectedDate(), total, input.urgency() == null ? "NORMAL" : input.urgency(), input.remark());
        long id = db.queryForObject("select last_insert_id()", Long.class);
        for (Item item : input.items()) db.update("insert into purchase_request_item(request_id,product_id,quantity,budget_unit_price,purpose) values(?,?,?,?,?)", id, item.productId(), item.quantity(), item.budgetUnitPrice(), item.purpose());
        return Api.ok(Map.of("id", id, "requestNo", no));
    }

    @PostMapping("/requests/{id}/submit") Api<?> submit(@PathVariable long id) {
        if (db.update("update purchase_request set status='PENDING_DEPARTMENT_APPROVAL' where id=? and applicant_id=? and status in ('DRAFT','REJECTED')", id, uid()) == 0) throw ApiException.conflict("当前状态不可提交或无权操作");
        return Api.ok("已提交部门审批");
    }

    @PostMapping("/requests/{id}/department-approve") @Transactional Api<?> departmentApprove(@PathVariable long id, @RequestBody Decision decision) {
        require("DEPARTMENT_MANAGER");
        if (!exists("select count(*) from purchase_request where id=? and department_id=?", id, departmentId())) throw ApiException.forbidden("只能审批本部门申请");
        return decide(id, "PENDING_DEPARTMENT_APPROVAL", "DEPARTMENT", "PENDING_PROCUREMENT_APPROVAL", decision.comment());
    }

    @PostMapping("/requests/{id}/procurement-approve") @Transactional Api<?> procurementApprove(@PathVariable long id, @RequestBody Decision decision) {
        require("PROCUREMENT_MANAGER");
        return decide(id, "PENDING_PROCUREMENT_APPROVAL", "PROCUREMENT", "APPROVED", decision.comment());
    }

    @PostMapping("/requests/{id}/reject") @Transactional Api<?> reject(@PathVariable long id, @RequestBody Decision decision) {
        String status = status(id);
        String stage;
        if (status.equals("PENDING_DEPARTMENT_APPROVAL")) { require("DEPARTMENT_MANAGER"); if (!exists("select count(*) from purchase_request where id=? and department_id=?", id, departmentId())) throw ApiException.forbidden("只能审批本部门申请"); stage = "DEPARTMENT"; }
        else if (status.equals("PENDING_PROCUREMENT_APPROVAL")) { require("PROCUREMENT_MANAGER"); stage = "PROCUREMENT"; }
        else throw ApiException.conflict("当前状态不可驳回");
        db.update("insert into approval_record(request_id,stage,approver_id,action,comment) values(?,?,?,?,?)", id, stage, uid(), "REJECT", decision.comment());
        db.update("update purchase_request set status='REJECTED' where id=?", id);
        return Api.ok("已驳回");
    }

    Api<?> decide(long id, String from, String stage, String to, String comment) {
        if (db.update("update purchase_request set status=? where id=? and status=?", to, id, from) == 0) throw ApiException.conflict("非法状态流转或已审批");
        db.update("insert into approval_record(request_id,stage,approver_id,action,comment) values(?,?,?,?,?)", id, stage, uid(), "APPROVE", comment);
        return Api.ok(to);
    }

    @PostMapping("/requests/{id}/quotations") @Transactional Api<?> quote(@PathVariable long id, @RequestBody Quote input) {
        require("PROCUREMENT_STAFF", "PROCUREMENT_MANAGER");
        String status = status(id);
        ensure(status.equals("APPROVED") || status.equals("QUOTING"), "只有审批通过的申请可以报价");
        ensure(input.supplierId() != null && exists("select count(*) from supplier where id=? and enabled=1 and deleted=0", input.supplierId()), "供应商不存在或已禁用");
        ensure(input.totalAmount() != null && input.totalAmount().compareTo(BigDecimal.ZERO) > 0, "报价金额必须大于零");
        ensure(input.deliveryDays() != null && input.deliveryDays() > 0, "交付天数必须大于零");
        ensure(input.selectionReason() != null && !input.selectionReason().isBlank(), "必须填写选商理由");
        if (status.equals("APPROVED")) db.update("update purchase_request set status='QUOTING' where id=?", id);
        db.update("insert into quotation(request_id,supplier_id,total_amount,delivery_days,remark,selected,selection_reason,created_by) values(?,?,?,?,?,1,?,?)", id, input.supplierId(), input.totalAmount(), input.deliveryDays(), input.remark(), input.selectionReason(), uid());
        return Api.ok(Map.of("quotationId", db.queryForObject("select last_insert_id()", Long.class)));
    }

    @PostMapping("/quotations/{id}/order") @Transactional Api<?> order(@PathVariable long id) {
        require("PROCUREMENT_STAFF", "PROCUREMENT_MANAGER");
        var quotes = db.queryForList("select * from quotation where id=? and selected=1", id);
        if (quotes.isEmpty()) throw ApiException.notFound("有效报价不存在");
        var quote = quotes.get(0); long requestId = ((Number) quote.get("request_id")).longValue();
        if (!status(requestId).equals("QUOTING")) throw ApiException.conflict("申请尚未询价或已生成订单");
        if (exists("select count(*) from purchase_order where request_id=? and status<>'CANCELLED'", requestId)) throw ApiException.conflict("该申请已生成订单");
        String no = "PO" + System.currentTimeMillis();
        db.update("insert into purchase_order(order_no,request_id,supplier_id,quotation_id,total_amount,status,created_by) values(?,?,?,?,?,'CREATED',?)", no, requestId, quote.get("supplier_id"), id, quote.get("total_amount"), uid());
        long orderId = db.queryForObject("select last_insert_id()", Long.class);
        BigDecimal total = (BigDecimal) quote.get("total_amount");
        BigDecimal budget = db.queryForObject("select budget from purchase_request where id=?", BigDecimal.class, requestId);
        BigDecimal factor = total.divide(budget, 8, java.math.RoundingMode.HALF_UP);
        db.update("insert into purchase_order_item(order_id,product_id,quantity,unit_price) select ?,product_id,quantity,round(budget_unit_price*?,2) from purchase_request_item where request_id=?", orderId, factor, requestId);
        db.update("update purchase_request set status='ORDERED' where id=?", requestId);
        return Api.ok(Map.of("orderId", orderId, "orderNo", no));
    }

    @GetMapping("/orders") Api<?> orders() { return Api.ok(db.queryForList("select o.*,s.name supplier,p.request_no from purchase_order o join supplier s on s.id=o.supplier_id join purchase_request p on p.id=o.request_id order by o.id desc")); }
    @GetMapping("/orders/{id}") Api<?> orderDetail(@PathVariable long id) {
        var rows = db.queryForList("select o.*,s.name supplier,p.request_no from purchase_order o join supplier s on s.id=o.supplier_id join purchase_request p on p.id=o.request_id where o.id=?", id);
        if (rows.isEmpty()) throw ApiException.notFound("订单不存在");
        Map<String,Object> result = new LinkedHashMap<>(rows.get(0));
        result.put("items", db.queryForList("select i.*,p.name product_name,p.unit from purchase_order_item i join product p on p.id=i.product_id where i.order_id=?", id));
        result.put("receipts", db.queryForList("select * from receipt where order_id=? order by id", id));
        return Api.ok(result);
    }

    @PostMapping("/orders/{id}/confirm") Api<?> confirm(@PathVariable long id) {
        require("PROCUREMENT_STAFF", "PROCUREMENT_MANAGER");
        if (db.update("update purchase_order set status='CONFIRMED' where id=? and status='CREATED'", id) == 0) throw ApiException.conflict("订单不可确认");
        return Api.ok("已确认");
    }

    @PostMapping("/orders/{id}/receipts") @Transactional Api<?> receipt(@PathVariable long id, @RequestBody ReceiptIn input) {
        require("WAREHOUSE");
        String orderStatus = db.queryForList("select status from purchase_order where id=?", id).stream().findFirst().map(x -> String.valueOf(x.get("status"))).orElseThrow(() -> ApiException.notFound("订单不存在"));
        if (!(orderStatus.equals("CONFIRMED") || orderStatus.equals("PARTIALLY_RECEIVED"))) throw ApiException.conflict("订单未确认或已结束");
        ensure(input.items() != null && !input.items().isEmpty(), "至少填写一条收货明细");
        for (ReceiptLine line : input.items()) {
            ensure(line.receivedQuantity() != null && line.receivedQuantity() > 0, "收货数量必须大于零");
            ensure(line.qualifiedQuantity() != null && line.unqualifiedQuantity() != null && line.qualifiedQuantity() >= 0 && line.unqualifiedQuantity() >= 0, "合格与不合格数量不能为负数");
            var remains = db.queryForList("select quantity-received_quantity remain_qty from purchase_order_item where id=? and order_id=?", line.orderItemId(), id);
            if (remains.isEmpty()) throw ApiException.notFound("订单明细不存在");
            int remain = ((Number) remains.get(0).get("remain_qty")).intValue();
            ensure(line.receivedQuantity() <= remain, "收货数量超过剩余数量");
            ensure(line.receivedQuantity() == line.qualifiedQuantity() + line.unqualifiedQuantity(), "到货数量必须等于合格与不合格数量之和");
        }
        String no = "RC" + System.currentTimeMillis();
        db.update("insert into receipt(receipt_no,order_id,warehouse_user_id,opinion) values(?,?,?,?)", no, id, uid(), input.opinion());
        long receiptId = db.queryForObject("select last_insert_id()", Long.class);
        for (ReceiptLine line : input.items()) {
            db.update("insert into receipt_item(receipt_id,order_item_id,received_quantity,qualified_quantity,unqualified_quantity) values(?,?,?,?,?)", receiptId, line.orderItemId(), line.receivedQuantity(), line.qualifiedQuantity(), line.unqualifiedQuantity());
            db.update("update purchase_order_item set received_quantity=received_quantity+? where id=?", line.receivedQuantity(), line.orderItemId());
        }
        int incomplete = db.queryForObject("select count(*) from purchase_order_item where order_id=? and received_quantity<quantity", Integer.class, id);
        db.update("update purchase_order set status=? where id=?", incomplete == 0 ? "RECEIVED" : "PARTIALLY_RECEIVED", id);
        if (incomplete == 0) db.update("update purchase_request set status='COMPLETED' where id=(select request_id from purchase_order where id=?)", id);
        return Api.ok(Map.of("receiptNo", no));
    }

    String status(long requestId) {
        var rows = db.queryForList("select status from purchase_request where id=?", requestId);
        if (rows.isEmpty()) throw ApiException.notFound("采购申请不存在");
        return String.valueOf(rows.get(0).get("status"));
    }
}
