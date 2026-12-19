export const ROLES = [
  { value: 'OWNER', label: 'Owner', description: 'Everything, including the team and settings.' },
  { value: 'INVENTORY_MANAGER', label: 'Inventory manager', description: 'Products, warehouses, stock and approvals.' },
  {
    value: 'WAREHOUSE_OPERATOR',
    label: 'Warehouse operator',
    description: 'Records stock movements and receives goods.',
  },
  {
    value: 'DEMAND_PLANNER',
    label: 'Demand planner',
    description: 'Imports sales, runs forecasts and sets reorder rules.',
  },
  { value: 'PURCHASING', label: 'Buyer', description: 'Suppliers and purchase orders.' },
  { value: 'ANALYST', label: 'Analyst', description: 'Read-only access to figures and history.' },
]

export function roleLabel(role) {
  return ROLES.find((r) => r.value === role)?.label ?? role
}

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })
const date = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' })

export function formatDateTime(iso) {
  return dateTime.format(new Date(iso))
}

export function formatDate(iso) {
  return date.format(new Date(iso))
}

/** A plain-English description of an audit event, without the actor's name. */
export function describeAuditEvent({ action, details = {} }) {
  switch (action) {
    case 'organization.created':
      return `created the organisation ${details.name}`
    case 'member.joined':
      return `joined as ${article(details.role)}`
    case 'member.invited':
      return `invited ${details.email} as ${article(details.role)}`
    case 'member.role_changed':
      return `changed ${details.member}’s role from ${roleLabel(details.from)} to ${roleLabel(details.to)}`
    case 'member.deactivated':
      return `removed ${details.member}’s access`
    case 'member.reactivated':
      return `restored ${details.member}’s access`
    case 'invitation.revoked':
      return `cancelled the invitation for ${details.email}`
    case 'organization.updated':
      return `updated the organisation’s ${listFields(details.fields)}`
    case 'organization.logo_changed':
      return 'changed the logo'
    case 'organization.logo_removed':
      return 'removed the logo'
    case 'category.created':
      return `added the category ${details.name}`
    case 'category.renamed':
      return `renamed the category ${details.from} to ${details.to}`
    case 'category.deleted':
      return `deleted the category ${details.name}`
    case 'product.created':
      return `added the product ${details.sku} · ${details.name}`
    case 'product.updated':
      return `updated product ${details.sku}’s ${listFields(details.fields)}`
    case 'product.archived':
      return `archived the product ${details.sku}`
    case 'product.restored':
      return `restored the product ${details.sku}`
    case 'supplier.created':
      return `added the supplier ${details.name}`
    case 'supplier.updated':
      return `updated supplier ${details.name}’s ${listFields(details.fields)}`
    case 'supplier.archived':
      return `archived the supplier ${details.name}`
    case 'supplier.restored':
      return `restored the supplier ${details.name}`
    case 'supplier_product.added':
      return `started buying ${details.sku} from ${details.supplier}${details.preferred ? ' (preferred)' : ''}`
    case 'supplier_product.updated':
      return `changed ${details.supplier}’s terms for ${details.sku}`
    case 'supplier_product.removed':
      return `stopped buying ${details.sku} from ${details.supplier}`
    case 'warehouse.created':
      return `added the warehouse ${details.code} · ${details.name}`
    case 'warehouse.updated':
      return `updated warehouse ${details.code}’s ${listFields(details.fields)}`
    case 'warehouse.archived':
      return `archived the warehouse ${details.code}`
    case 'warehouse.restored':
      return `restored the warehouse ${details.code}`
    case 'location.added':
      return `added bin ${details.location} in ${details.warehouse}`
    case 'location.updated':
      return `changed bin ${details.location} in ${details.warehouse}`
    case 'location.archived':
      return `archived bin ${details.location} in ${details.warehouse}`
    case 'location.restored':
      return `restored bin ${details.location} in ${details.warehouse}`
    case 'stock.adjusted':
      return `adjusted ${details.sku} in ${details.warehouse} by ${details.change} (${(details.reason ?? '').toLowerCase()})`
    case 'stock.reversed':
      return `reversed a ${(details.type ?? '').toLowerCase()} of ${details.sku} in ${details.warehouse}`
    case 'transfer.cancelled':
      return `cancelled a transfer of ${details.quantity} ${details.sku}`
    case 'reservation.cancelled':
      return `cancelled the reservation ${details.reference} for ${details.sku}`
    case 'import.committed':
      return `imported ${details.rows} rows from ${details.file}${details.skipped ? ` (skipped ${details.skipped})` : ''}`
    case 'import.undone':
      return `undid the import of ${details.file}`
    case 'forecast.started':
      return `started a forecast (${details.method === 'AUTO' ? 'auto' : details.method?.toLowerCase().replaceAll('_', ' ')}, ${details.horizonWeeks} weeks ahead)`
    case 'replenishment.calculated':
      return `worked out order suggestions (${details.toOrder} to order of ${details.items})`
    case 'replenishment.decided': {
      const what = { ACCEPTED: 'accepted', OVERRIDDEN: 'changed', DISMISSED: 'dismissed', PENDING: 'reopened' }[
        details.decision
      ]
      const qty = details.decision === 'OVERRIDDEN' ? ` to ${details.quantity} (suggested ${details.suggested})` : ''
      return `${what} the suggestion for ${details.sku} in ${details.warehouse}${qty}${details.reason ? `: ${details.reason}` : ''}`
    }
    case 'replenishment.settings_changed':
      return `changed the reorder defaults to ${Number(details.serviceLevel) * 100}% service, ${details.reviewPeriodDays}-day review`
    case 'replenishment.policy_changed':
      return `changed the reorder rule for ${details.sku} in ${details.warehouse}`
    case 'replenishment.policy_removed':
      return `set ${details.sku} in ${details.warehouse} back to the reorder defaults`
    case 'purchase_order.created':
      return `drafted purchase order ${details.number} (${details.lines} ${details.lines === 1 ? 'line' : 'lines'}${details.from ? `, from ${details.from}` : ''})`
    case 'purchase_order.updated':
      return `changed draft purchase order ${details.number}`
    case 'purchase_order.approved':
      return `approved purchase order ${details.number}${details.ownOrder ? ' (their own, as the owner)' : ''}`
    case 'purchase_order.reopened':
      return `moved purchase order ${details.number} back to draft`
    case 'purchase_order.sent':
      return `marked purchase order ${details.number} as sent${details.via ? ` (${details.via})` : ''}`
    case 'purchase_order.received':
      return `received ${details.received} against ${details.number}${details.complete ? ', completing it' : ''}`
    case 'purchase_order.cancelled':
      return `cancelled purchase order ${details.number}: ${details.reason}`
    case 'purchase_order.closed':
      return `closed purchase order ${details.number} short: ${details.reason}`
    case 'analytics.exported':
      return `downloaded the ${String(details.kind).replaceAll('-', ' ')} list (${details.rows} rows)`
    case 'auth.signed_in':
      return 'signed in'
    case 'auth.password_reset':
      return 'reset their password'
    default:
      return action
  }
}

const FIELD_LABELS = {
  displayName: 'name',
  legalName: 'legal name',
  taxNumber: 'tax number',
  addressLine1: 'address',
  addressLine2: 'address',
  postalCode: 'postal code',
  countryCode: 'country',
  defaultCurrency: 'currency',
  timeZone: 'time zone',
  purchaseOrderPrefix: 'purchase order prefix',
  sku: 'SKU',
  categoryId: 'category',
  unitCost: 'standard cost',
  contactName: 'contact',
  defaultLeadTimeDays: 'lead time',
  allowNegativeStock: 'negative stock setting',
}

function listFields(fields = []) {
  const names = [...new Set(fields.map((f) => FIELD_LABELS[f] ?? f))]
  if (names.length <= 1) return `${names[0] ?? 'details'}`
  return `${names.slice(0, -1).join(', ')} and ${names.at(-1)}`
}

/** "9.0000" becomes "9", "2.5000" becomes "2.5". */
export function trimRate(rate) {
  return String(rate)
    .replace(/(\.\d*?)0+$/, '$1')
    .replace(/\.$/, '')
}

function article(role) {
  const label = roleLabel(role)
  return `${/^[AEIOU]/.test(label) ? 'an' : 'a'} ${label}`
}
