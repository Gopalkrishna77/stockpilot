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
