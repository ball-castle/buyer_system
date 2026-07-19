<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as echarts from 'echarts'
import api, { messageOf } from './api'

const logged = ref(!!localStorage.getItem('token'))
const username = ref(localStorage.getItem('username') || 'employee')
const password = ref('Admin@123')
const roles = ref<string[]>(JSON.parse(localStorage.getItem('roles') || '[]'))
const page = ref('看板')
const loading = ref(false)
const rows = ref<any[]>([])
const products = ref<any[]>([])
const suppliers = ref<any[]>([])
const dashboard = ref<any>({})
const chart = ref<HTMLElement>()
const form = ref({ purpose: '办公设备采购', expectedDate: '2026-08-01', urgency: 'NORMAL', remark: '', items: [{ productId: 1, quantity: 4, budgetUnitPrice: 6800, purpose: '研发使用' }] })
const is = (...allowed: string[]) => allowed.some(r => roles.value.includes(r))
const menus = computed(() => ['看板', '采购申请', '采购订单', '供应商'])

async function login() {
  try {
    const { data } = await api.post('/api/auth/login', { username: username.value, password: password.value })
    localStorage.setItem('token', data.data.token); localStorage.setItem('username', username.value)
    localStorage.setItem('roles', JSON.stringify(data.data.roles)); roles.value = data.data.roles; logged.value = true
    ElMessage.success('登录成功'); await load('看板')
  } catch (e) { ElMessage.error(messageOf(e)) }
}
function logout() { localStorage.clear(); roles.value = []; logged.value = false }
function expired() { logged.value = false; ElMessage.warning('登录已失效，请重新登录') }

async function load(name: string) {
  page.value = name; loading.value = true
  try {
    if (name === '看板') {
      dashboard.value = (await api.get('/api/dashboard')).data.data
      await nextTick(); if (chart.value) echarts.init(chart.value).setOption({ tooltip: {}, xAxis: { type: 'category', data: dashboard.value.department?.map((x:any) => x.name) }, yAxis: { type: 'value' }, series: [{ type: 'bar', data: dashboard.value.department?.map((x:any) => x.value), itemStyle: { color: '#409eff' } }] })
    } else if (name === '采购申请') {
      rows.value = (await api.get('/api/requests')).data.data
      products.value = (await api.get('/api/products')).data.data
      suppliers.value = (await api.get('/api/suppliers')).data.data
    } else if (name === '采购订单') rows.value = (await api.get('/api/orders')).data.data
    else rows.value = (await api.get('/api/suppliers')).data.data
  } catch (e) { ElMessage.error(messageOf(e)); rows.value = [] } finally { loading.value = false }
}
async function action(work: () => Promise<any>, success: string) { try { await work(); ElMessage.success(success); await load(page.value) } catch (e) { ElMessage.error(messageOf(e)) } }
async function create() { await action(() => api.post('/api/requests', form.value), '申请草稿已创建') }
async function submit(id: number) { await action(() => api.post(`/api/requests/${id}/submit`), '已提交审批') }
async function approve(row: any) {
  const url = row.status === 'PENDING_DEPARTMENT_APPROVAL' ? 'department-approve' : 'procurement-approve'
  await action(() => api.post(`/api/requests/${row.id}/${url}`, { comment: '同意采购' }), '审批通过')
}
async function reject(id: number) {
  const { value } = await ElMessageBox.prompt('请输入驳回原因', '驳回申请', { inputValue: '资料需要补充' })
  await action(() => api.post(`/api/requests/${id}/reject`, { comment: value }), '已驳回')
}
async function quoteAndOrder(row: any) {
  const supplier = suppliers.value[0]
  if (!supplier) return ElMessage.error('没有可用供应商')
  try {
    const quote = await api.post(`/api/requests/${row.id}/quotations`, { supplierId: supplier.id, totalAmount: row.budget, deliveryDays: 7, remark: '平台录入报价', selectionReason: '综合价格、交期与信用评分最优' })
    await api.post(`/api/quotations/${quote.data.data.quotationId}/order`)
    ElMessage.success('报价已保存并生成订单'); await load('采购申请')
  } catch (e) { ElMessage.error(messageOf(e)) }
}
async function confirm(id: number) { await action(() => api.post(`/api/orders/${id}/confirm`), '订单已确认') }
async function receive(row: any) {
  try {
    const detail = (await api.get(`/api/orders/${row.id}`)).data.data
    const item = detail.items.find((x:any) => x.received_quantity < x.quantity)
    if (!item) return ElMessage.info('订单已经全部收货')
    const remain = item.quantity - item.received_quantity
    const { value } = await ElMessageBox.prompt(`剩余 ${remain}，请输入本次收货数量`, '分批验收', { inputValue: String(Math.min(1, remain)), inputPattern: /^[1-9]\d*$/, inputErrorMessage: '请输入正整数' })
    const qty = Number(value)
    await api.post(`/api/orders/${row.id}/receipts`, { opinion: '验收合格', items: [{ orderItemId: item.id, receivedQuantity: qty, qualifiedQuantity: qty, unqualifiedQuantity: 0 }] })
    ElMessage.success('收货记录已保存'); await load('采购订单')
  } catch (e) { ElMessage.error(messageOf(e)) }
}
onMounted(() => { window.addEventListener('auth-expired', expired); if (logged.value) load('看板') })
onUnmounted(() => window.removeEventListener('auth-expired', expired))
</script>

<template>
  <el-container v-if="logged" class="shell">
    <el-aside width="220px"><div class="brand">企业采购平台</div><el-menu :default-active="page" @select="load"><el-menu-item v-for="m in menus" :key="m" :index="m">{{ m }}</el-menu-item></el-menu></el-aside>
    <el-container><el-header><span>{{ page }}</span><span>{{ username }} · {{ roles.join(' / ') }}　<el-button @click="logout">退出</el-button></span></el-header>
      <el-main v-loading="loading">
        <template v-if="page === '看板'"><el-row :gutter="16"><el-col :span="6" v-for="(v,k) in {采购总金额:dashboard.totalAmount,本月采购:dashboard.monthAmount,待审批:dashboard.pending,订单完成率:(dashboard.completionRate||0)+'%'}" :key="k"><el-card><span>{{ k }}</span><h2>{{ v }}</h2></el-card></el-col></el-row><el-card class="chart-card"><div ref="chart" class="chart"></div></el-card></template>
        <template v-else-if="page === '采购申请'">
          <el-card v-if="is('EMPLOYEE','SYSTEM_ADMIN')" class="form-card"><el-form inline><el-form-item label="用途"><el-input v-model="form.purpose"/></el-form-item><el-form-item label="商品"><el-select v-model="form.items[0].productId" style="width:180px"><el-option v-for="p in products" :key="p.id" :label="p.name" :value="p.id"/></el-select></el-form-item><el-form-item label="数量"><el-input-number v-model="form.items[0].quantity" :min="1"/></el-form-item><el-button type="primary" @click="create">新建草稿</el-button></el-form></el-card>
          <el-empty v-if="!rows.length"/><el-table v-else :data="rows"><el-table-column prop="request_no" label="申请编号" min-width="170"/><el-table-column prop="applicant" label="申请人"/><el-table-column prop="purpose" label="用途"/><el-table-column prop="budget" label="预算"/><el-table-column label="状态" min-width="210"><template #default="s"><el-tag>{{ s.row.status }}</el-tag></template></el-table-column><el-table-column label="操作" min-width="260"><template #default="s"><el-button v-if="is('EMPLOYEE','SYSTEM_ADMIN')&&(s.row.status==='DRAFT'||s.row.status==='REJECTED')" @click="submit(s.row.id)">提交</el-button><template v-if="(is('DEPARTMENT_MANAGER')&&s.row.status==='PENDING_DEPARTMENT_APPROVAL')||(is('PROCUREMENT_MANAGER')&&s.row.status==='PENDING_PROCUREMENT_APPROVAL')"><el-button type="success" @click="approve(s.row)">通过</el-button><el-button type="danger" @click="reject(s.row.id)">驳回</el-button></template><el-button v-if="is('PROCUREMENT_STAFF','PROCUREMENT_MANAGER')&&s.row.status==='APPROVED'" type="primary" @click="quoteAndOrder(s.row)">报价并生成订单</el-button></template></el-table-column></el-table>
        </template>
        <template v-else-if="page === '采购订单'"><el-empty v-if="!rows.length"/><el-table v-else :data="rows"><el-table-column prop="order_no" label="订单编号" min-width="170"/><el-table-column prop="supplier" label="供应商"/><el-table-column prop="total_amount" label="金额"/><el-table-column label="状态"><template #default="s"><el-tag>{{ s.row.status }}</el-tag></template></el-table-column><el-table-column label="操作"><template #default="s"><el-button v-if="is('PROCUREMENT_STAFF','PROCUREMENT_MANAGER')&&s.row.status==='CREATED'" @click="confirm(s.row.id)">确认订单</el-button><el-button v-if="is('WAREHOUSE')&&(s.row.status==='CONFIRMED'||s.row.status==='PARTIALLY_RECEIVED')" type="primary" @click="receive(s.row)">分批收货</el-button></template></el-table-column></el-table></template>
        <template v-else><el-empty v-if="!rows.length"/><el-table v-else :data="rows"><el-table-column prop="code" label="编号"/><el-table-column prop="name" label="供应商"/><el-table-column prop="grade" label="等级"/><el-table-column prop="credit_score" label="信用评分"/><el-table-column prop="on_time_rate" label="准时率"/></el-table></template>
      </el-main></el-container>
  </el-container>
  <div v-else class="login"><el-card><h2>企业采购管理平台</h2><el-input v-model="username" placeholder="账号"/><el-input v-model="password" type="password" show-password/><el-button type="primary" @click="login">登录</el-button><p>employee / Admin@123</p></el-card></div>
</template>

<style>
*{box-sizing:border-box}body{margin:0;font-family:Arial,"Microsoft YaHei",sans-serif}.shell{min-height:100vh}.el-aside{border-right:1px solid #e8e8e8}.brand{padding:22px;font-size:19px;font-weight:700}.el-header{display:flex;align-items:center;justify-content:space-between;border-bottom:1px solid #eee}.el-main{background:#f5f7fa;overflow-x:hidden}.form-card,.chart-card{margin-bottom:18px}.chart{height:380px}.login{height:100vh;display:grid;place-items:center;background:linear-gradient(135deg,#eef5ff,#f8fbff)}.login .el-card{width:380px}.login .el-input,.login .el-button{width:100%;margin:8px 0}@media(max-width:1000px){.el-aside{width:170px!important}.el-col-6{max-width:50%;flex:0 0 50%;margin-bottom:12px}}
</style>
