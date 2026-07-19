param([string]$BaseUrl = 'http://127.0.0.1:8080', [string]$FrontendUrl = 'http://127.0.0.1:5173')
$ErrorActionPreference = 'Stop'
$results = [System.Collections.Generic.List[string]]::new()

function Call-Api([string]$Method, [string]$Path, $Body = $null, [string]$Token = '') {
    $headers = @{}
    if ($Token) { $headers.Authorization = "Bearer $Token" }
    $args = @{ Uri = "$BaseUrl$Path"; Method = $Method; Headers = $headers; SkipHttpErrorCheck = $true; TimeoutSec = 60 }
    if ($null -ne $Body) { $args.ContentType = 'application/json'; $args.Body = ($Body | ConvertTo-Json -Depth 8 -Compress) }
    $response = Invoke-WebRequest @args
    $json = $null
    if ($response.Content) { try { $json = $response.Content | ConvertFrom-Json } catch {} }
    [pscustomobject]@{ Status = [int]$response.StatusCode; Json = $json }
}
function Expect([string]$Name, $Response, [int[]]$Statuses) {
    if ($Statuses -notcontains $Response.Status) { throw "$Name expected $($Statuses -join '/') but got $($Response.Status): $($Response.Json.message)" }
    $results.Add("PASS`t$Name`tHTTP $($Response.Status)")
}
function Login([string]$User) {
    $r = Call-Api POST '/api/auth/login' @{ username = $User; password = 'Admin@123' }
    Expect "login-$User" $r @(200)
    return $r.Json.data.token
}

Expect 'health' (Call-Api GET '/api/health') @(200)
$front = Invoke-WebRequest $FrontendUrl -SkipHttpErrorCheck -TimeoutSec 20
if ($front.StatusCode -ne 200) { throw "frontend expected 200 but got $($front.StatusCode)" }
$results.Add("PASS`tfrontend`tHTTP 200")
Expect 'unauthenticated-protected-api' (Call-Api GET '/api/requests') @(401)
Expect 'invalid-token' (Call-Api GET '/api/requests' $null 'invalid.jwt.token') @(401)
Expect 'wrong-password' (Call-Api POST '/api/auth/login' @{ username = 'employee'; password = 'wrong' }) @(401)

$employee = Login 'employee'
$manager = Login 'manager'
$buyer = Login 'buyer'
$procurementManager = Login 'procurement_manager'
$warehouse = Login 'warehouse'

$invalid = Call-Api POST '/api/requests' @{ purpose='非法数量'; expectedDate='2026-08-01'; items=@(@{productId=1;quantity=0;budgetUnitPrice=100;purpose='test'}) } $employee
Expect 'reject-zero-quantity' $invalid @(400)
$invalidProduct = Call-Api POST '/api/requests' @{ purpose='非法商品'; expectedDate='2026-08-01'; items=@(@{productId=999999;quantity=1;budgetUnitPrice=100;purpose='test'}) } $employee
Expect 'reject-missing-product' $invalidProduct @(400)

$create = Call-Api POST '/api/requests' @{ purpose='自动验收主流程'; expectedDate='2026-08-01'; urgency='NORMAL'; items=@(@{productId=1;quantity=4;budgetUnitPrice=6800;purpose='研发设备'}) } $employee
Expect 'create-request' $create @(200); $requestId = [long]$create.Json.data.id
Expect 'submit-request' (Call-Api POST "/api/requests/$requestId/submit" $null $employee) @(200)
Expect 'employee-cannot-approve' (Call-Api POST "/api/requests/$requestId/department-approve" @{comment='越权'} $employee) @(403)
Expect 'department-approve' (Call-Api POST "/api/requests/$requestId/department-approve" @{comment='部门同意'} $manager) @(200)
Expect 'duplicate-department-approve' (Call-Api POST "/api/requests/$requestId/department-approve" @{comment='重复'} $manager) @(409)
Expect 'procurement-approve' (Call-Api POST "/api/requests/$requestId/procurement-approve" @{comment='采购同意'} $procurementManager) @(200)
Expect 'reject-missing-supplier' (Call-Api POST "/api/requests/$requestId/quotations" @{supplierId=999999;totalAmount=24000;deliveryDays=7;selectionReason='无效'} $buyer) @(400)
$quote = Call-Api POST "/api/requests/$requestId/quotations" @{supplierId=1;totalAmount=24000;deliveryDays=7;remark='自动验收';selectionReason='价格与交期综合最优'} $buyer
Expect 'create-selected-quotation' $quote @(200); $quoteId = [long]$quote.Json.data.quotationId
$order = Call-Api POST "/api/quotations/$quoteId/order" $null $buyer
Expect 'generate-order' $order @(200); $orderId = [long]$order.Json.data.orderId
Expect 'reject-duplicate-order' (Call-Api POST "/api/quotations/$quoteId/order" $null $buyer) @(409)
Expect 'confirm-order' (Call-Api POST "/api/orders/$orderId/confirm" $null $buyer) @(200)
$detail = Call-Api GET "/api/orders/$orderId" $null $warehouse
Expect 'order-detail' $detail @(200); $orderItemId = [long]$detail.Json.data.items[0].id
Expect 'partial-receipt' (Call-Api POST "/api/orders/$orderId/receipts" @{opinion='首批验收';items=@(@{orderItemId=$orderItemId;receivedQuantity=2;qualifiedQuantity=2;unqualifiedQuantity=0})} $warehouse) @(200)
Expect 'reject-over-receipt' (Call-Api POST "/api/orders/$orderId/receipts" @{opinion='超量';items=@(@{orderItemId=$orderItemId;receivedQuantity=3;qualifiedQuantity=3;unqualifiedQuantity=0})} $warehouse) @(400)
Expect 'complete-receipt' (Call-Api POST "/api/orders/$orderId/receipts" @{opinion='尾批验收';items=@(@{orderItemId=$orderItemId;receivedQuantity=2;qualifiedQuantity=2;unqualifiedQuantity=0})} $warehouse) @(200)
Expect 'reject-receipt-after-complete' (Call-Api POST "/api/orders/$orderId/receipts" @{opinion='重复';items=@(@{orderItemId=$orderItemId;receivedQuantity=1;qualifiedQuantity=1;unqualifiedQuantity=0})} $warehouse) @(409)
$completed = Call-Api GET "/api/requests/$requestId" $null $employee
Expect 'request-detail-completed' $completed @(200)
if ($completed.Json.data.status -ne 'COMPLETED') { throw "request status expected COMPLETED but got $($completed.Json.data.status)" }
$results.Add("PASS`trequest-status`tCOMPLETED")

$rejected = Call-Api POST '/api/requests' @{ purpose='驳回流程'; expectedDate='2026-08-01'; items=@(@{productId=2;quantity=1;budgetUnitPrice=180;purpose='测试驳回'}) } $employee
Expect 'create-reject-case' $rejected @(200); $rejectId = [long]$rejected.Json.data.id
Expect 'submit-reject-case' (Call-Api POST "/api/requests/$rejectId/submit" $null $employee) @(200)
Expect 'department-reject' (Call-Api POST "/api/requests/$rejectId/reject" @{comment='资料不完整'} $manager) @(200)
$rejectDetail = Call-Api GET "/api/requests/$rejectId" $null $employee
if ($rejectDetail.Json.data.status -ne 'REJECTED') { throw 'reject status verification failed' }
$results.Add("PASS`treject-status`tREJECTED")

$dash = Call-Api GET '/api/dashboard' $null $employee
Expect 'dashboard' $dash @(200)
if ([decimal]$dash.Json.data.totalAmount -lt 24000) { throw 'dashboard total amount was not updated' }
$results.Add("PASS`tdashboard-total`t$($dash.Json.data.totalAmount)")

$results | ForEach-Object { Write-Output $_ }
Write-Output "SUMMARY`tPASS=$($results.Count)`tREQUEST_ID=$requestId`tORDER_ID=$orderId"
