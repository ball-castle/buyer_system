# 企业采购管理与数据分析平台

一个可实际运行的采购闭环演示项目，覆盖 JWT/RBAC 登录、采购申请、部门与采购两级审批、驳回、供应商报价与选商、订单确认、分批验收、超量拦截和 ECharts 实时看板。

## 一键启动

前提：Docker Desktop 已启动。

```powershell
cd C:\Users\TSOU\Desktop\buyer_system
Copy-Item .env.example .env -ErrorAction SilentlyContinue
docker compose up --build -d
docker compose ps
```

访问地址：

- 前端：http://localhost:5173
- 后端：http://localhost:8080
- Swagger：http://localhost:8080/swagger-ui.html
- 健康检查：http://localhost:8080/api/health

停止与重启：

```powershell
docker compose down       # 保留 MySQL 数据卷
docker compose up -d      # 重新启动并保留业务数据
```

如需清空并重新导入演示数据：

```powershell
docker compose down -v
docker compose up -d
```

## 演示账号

统一密码：`Admin@123`。正式环境必须更换密码和 `.env` 中的 JWT/MySQL 密钥。

| 账号 | 角色 | 核心操作 |
|---|---|---|
| admin | SYSTEM_ADMIN | 全量数据 |
| employee | EMPLOYEE | 创建、提交采购申请 |
| manager | DEPARTMENT_MANAGER | 本部门一级审批/驳回 |
| buyer | PROCUREMENT_STAFF | 报价、生成和确认订单 |
| procurement_manager | PROCUREMENT_MANAGER | 二级审批及采购操作 |
| finance | FINANCE | 全量采购数据查看 |
| warehouse | WAREHOUSE | 分批验收入库 |

## 采购流程

```text
员工创建并提交
→ 部门经理审批
→ 采购经理审批
→ 采购员录入报价和选商理由
→ 生成并确认订单
→ 仓库分批收货
→ 订单 RECEIVED / 申请 COMPLETED
```

服务端通过事务与状态条件更新防止重复审批、重复订单、非法状态流转和超量收货。员工仅查看本人申请，部门经理仅查看/审批本部门申请，采购、财务、仓库按职责查看全量流程数据。

## 构建与验收

```powershell
cd frontend
npm install
npm run check
npm run build

cd ..\backend
.\mvnw.cmd clean test
.\mvnw.cmd clean package

cd ..
.\scripts\verify.ps1
```

`verify.ps1` 会真实调用运行中的接口，验证 36 个正常/异常流程断言，且不会输出 JWT。执行证据位于 `artifacts/logs/`。

## 数据库与架构

MySQL 初始化脚本位于 `backend/src/main/resources/db/`。Compose 明确按 `01-schema.sql`、`02-data.sql` 顺序挂载，避免数据先于表结构执行；初始化使用 UTF-8。架构、ER 图和状态机见 `docs/architecture.md`。

## 常见问题

- Docker Hub 不稳定：Dockerfile 已使用项目级 `dockerproxy.net` 获取 Maven/JRE/Node/Nginx，不修改 Docker Desktop 全局配置；MySQL 镜像首次成功获取后会使用本地缓存。
- 3306/8080/5173 被占用：先停止占用端口的本机服务，或统一修改 Compose 端口及访问地址。
- 登录后显示 401：Token 已失效，前端会清理登录状态并提示重新登录。

## 简历描述参考

设计并实现企业采购管理平台，基于 Spring Security + JWT 实现 RBAC 与部门数据范围；以事务状态机实现两级审批、报价选商、订单生成和分批验收，拦截重复审批、重复订单及超量收货；基于 Vue 3、Element Plus 与 ECharts 实现角色工作台和实时采购看板，并使用 Docker Compose 与自动化脚本完成端到端验收。
