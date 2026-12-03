export const roleLabels = {
  IDENTITY_ADMIN: '身份管理员',
  SALES: '销售',
  PLANNER: '计划员',
  PURCHASER: '采购员',
  PURCHASE_APPROVER: '采购审批员',
  WAREHOUSE: '仓管',
  INVENTORY_APPROVER: '库存审批员',
  OPERATOR: '车间操作员',
  QUALITY_INSPECTOR: '质检员',
  QUALITY_APPROVER: '质量审批员',
  MAINTENANCE: '设备维护',
  ANALYST: '分析员',
  INVESTIGATOR: '调查员',
  SUPPLIER: '供应商',
}

export type Role = keyof typeof roleLabels
export type SubjectType = 'INTERNAL' | 'SUPPLIER'
export type Action = 'MANAGE_MEMBERS' | 'VIEW_AUDIT' | 'MASTER_DATA' | 'PURCHASE' | 'PURCHASE_APPROVAL'
  | 'SUPPLIER_ORDERS' | 'RECEIVING' | 'STOCK_OPERATIONS' | 'STOCK_APPROVAL' | 'IQC_ENTRY' | 'IQC_APPROVAL'
  | 'SALES_SETUP' | 'SALES_ORDERS' | 'SALES_VIEW' | 'SHIPMENT' | 'PRODUCTION_SETUP' | 'PRODUCTION_PLAN'
  | 'PRODUCTION_EXECUTE' | 'PRODUCTION_MATERIAL' | 'FQC_ENTRY' | 'FQC_APPROVAL' | 'TRACE'
  | 'QUALITY_ENTRY' | 'QUALITY_APPROVAL' | 'PRODUCTION_EXCEPTION' | 'CORRECTION_ENTRY' | 'CORRECTION_REVIEW' | 'CORRECTION_REPLY'
  | 'MAINTENANCE_WRITE' | 'MAINTENANCE_VIEW' | 'MAINTENANCE_REPORT' | 'MAINTENANCE_SPARES' | 'OPERATIONS_REPORT'
  | 'QUALITY_INVESTIGATION' | 'DELIVERY_INVESTIGATION'

export interface Factory {
  id: string
  code: string
  name: string
  timeZone: string
}

export interface FactoryAccess {
  factory: Factory
  roles: Role[]
  allowedActions: Action[]
}

export interface Session {
  id: string
  username: string
  subjectType: SubjectType
  factories: FactoryAccess[]
}

export interface Membership {
  id: string
  username: string
  subjectType: SubjectType
  supplierId: string | null
  active: boolean
  version: number
  roles: Role[]
}

export interface AuditEvent {
  id: string
  actorUsername: string
  action: string
  objectId: string
  objectVersion: number
  occurredAt: string
  requestId: string
  summary: string
}
