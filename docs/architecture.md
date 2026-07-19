# 架构与流程

```mermaid
flowchart LR
 V[Vue 3 / Element Plus / ECharts] -->|JWT REST| S[Spring Boot]
 S --> R[Spring Security RBAC]
 S --> M[采购状态机服务]
 S --> D[(MySQL 8)]
```

```mermaid
stateDiagram-v2
 DRAFT --> PENDING_DEPARTMENT_APPROVAL: 提交
 PENDING_DEPARTMENT_APPROVAL --> PENDING_PROCUREMENT_APPROVAL: 部门通过
 PENDING_PROCUREMENT_APPROVAL --> APPROVED: 采购通过
 PENDING_DEPARTMENT_APPROVAL --> REJECTED: 驳回
 PENDING_PROCUREMENT_APPROVAL --> REJECTED: 驳回
 REJECTED --> DRAFT: 修改
 APPROVED --> QUOTING: 发起询价
 QUOTING --> ORDERED: 生成订单
 ORDERED --> RECEIVING: 收货
 RECEIVING --> COMPLETED: 全部收货
```

## ER 图

```mermaid
erDiagram
 DEPARTMENT ||--o{ APP_USER : contains
 APP_USER }o--o{ ROLE : user_role
 ROLE }o--o{ PERMISSION : role_permission
 APP_USER ||--o{ PURCHASE_REQUEST : creates
 PURCHASE_REQUEST ||--|{ REQUEST_ITEM : includes
 PURCHASE_REQUEST ||--o{ APPROVAL_RECORD : audited
 PURCHASE_REQUEST ||--o{ QUOTATION : quotes
 SUPPLIER ||--o{ QUOTATION : submits
 PURCHASE_REQUEST ||--o{ PURCHASE_ORDER : sources
 PURCHASE_ORDER ||--|{ ORDER_ITEM : includes
 PURCHASE_ORDER ||--o{ RECEIPT : receives
 RECEIPT ||--|{ RECEIPT_ITEM : includes
```
