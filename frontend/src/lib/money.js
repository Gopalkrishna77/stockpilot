const formatters = new Map()

/**
 * Formats an amount the server sent as a string, such as "1061.99", in its currency. This is
 * for display only: no arithmetic happens here, so floating point can't change any value.
 */
export function formatMoney(amount, currency) {
  if (amount === null || amount === undefined || amount === '') return '—'
  const key = currency
  if (!formatters.has(key)) {
    formatters.set(key, new Intl.NumberFormat(undefined, { style: 'currency', currency }))
  }
  return formatters.get(key).format(Number(amount))
}

/** "3.5000" becomes "3.5". */
export function trimNumber(value) {
  return String(value)
    .replace(/(\.\d*?)0+$/, '$1')
    .replace(/\.$/, '')
}

/** Today as YYYY-MM-DD in the browser's time zone. */
export function todayIso() {
  return isoDate(new Date())
}

export function addDays(iso, days) {
  const [y, m, d] = iso.split('-').map(Number)
  return isoDate(new Date(y, m - 1, d + days))
}

function isoDate(date) {
  const pad = (n) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' })

/** Formats YYYY-MM-DD without shifting it through a time zone. */
export function formatIsoDate(iso) {
  if (!iso) return '—'
  const [y, m, d] = iso.split('-').map(Number)
  return dateFormat.format(new Date(y, m - 1, d))
}
