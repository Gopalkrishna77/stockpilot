export const STATUSES = {
  ORDER: { label: 'Order', tone: 'wait' },
  ENOUGH: { label: 'Enough stock', tone: 'good' },
  NO_FORECAST: { label: 'No forecast', tone: 'neutral' },
  NO_SUPPLIER: { label: 'No supplier', tone: 'neutral' },
  EXCLUDED: { label: 'Not reordered', tone: 'neutral' },
}

export const DECISIONS = {
  PENDING: { label: 'To decide', tone: 'neutral' },
  ACCEPTED: { label: 'Accepted', tone: 'good' },
  OVERRIDDEN: { label: 'Changed', tone: 'wait' },
  DISMISSED: { label: 'Dismissed', tone: 'neutral' },
}

export const FILTERS = [
  ['ORDER', 'To order'],
  ['ENOUGH', 'Enough stock'],
  ['NO_FORECAST', 'No forecast'],
  ['NO_SUPPLIER', 'No supplier'],
  ['ALL', 'All'],
]

export function servicePercent(level) {
  if (level === null || level === undefined) return '—'
  return `${Number((Number(level) * 100).toFixed(1))}%`
}
