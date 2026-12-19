import { formatQuantity, unitLabel } from '../../lib/units.js'

export const MOVEMENT_TYPES = {
  RECEIPT: 'Received',
  SHIPMENT: 'Shipped',
  RETURN: 'Customer return',
  ADJUSTMENT: 'Adjustment',
  TRANSFER_OUT: 'Transfer out',
  TRANSFER_IN: 'Transfer in',
  REVERSAL: 'Reversal',
}

export const REASONS = {
  COUNT: 'Stock count',
  DAMAGED: 'Damaged',
  EXPIRED: 'Expired',
  LOST: 'Lost or stolen',
  FOUND: 'Found',
  OTHER: 'Other',
}

/** "+12 case" or "−3.5 kg", with a real minus sign. */
export function signedQuantity(quantity, unit) {
  const negative = String(quantity).startsWith('-')
  const amount = formatQuantity(negative ? String(quantity).slice(1) : quantity)
  return `${negative ? '−' : '+'}${amount} ${unitLabel(unit)}`
}

export function newKey() {
  return crypto.randomUUID()
}
