/** The units products are counted in, as in Unit.java. Weights and volumes allow 3 decimals. */
export const UNITS = [
  { value: 'EACH', label: 'Each', decimals: 0 },
  { value: 'CASE', label: 'Case', decimals: 0 },
  { value: 'PACK', label: 'Pack', decimals: 0 },
  { value: 'BAG', label: 'Bag', decimals: 0 },
  { value: 'BOTTLE', label: 'Bottle', decimals: 0 },
  { value: 'KG', label: 'Kilogram (kg)', decimals: 3 },
  { value: 'L', label: 'Litre (L)', decimals: 3 },
]

const SHORT = { EACH: 'each', CASE: 'case', PACK: 'pack', BAG: 'bag', BOTTLE: 'bottle', KG: 'kg', L: 'L' }

export function unitLabel(unit) {
  return SHORT[unit] ?? unit
}

/** "10.000" becomes "10"; "2.500" becomes "2.5". Quantities arrive as exact strings. */
export function formatQuantity(value) {
  if (value === null || value === undefined) return '—'
  const [whole, fraction = ''] = String(value).split('.')
  const trimmed = fraction.replace(/0+$/, '')
  return `${Number(whole).toLocaleString()}${trimmed ? `.${trimmed}` : ''}`
}

/** A quantity typed by hand, checked against the unit's decimal places. */
export function quantityError(text, unit) {
  const decimals = UNITS.find((u) => u.value === unit)?.decimals ?? 0
  if (!/^\d{1,12}(\.\d+)?$/.test(text.trim())) return 'Enter a number.'
  if (Number(text) <= 0) return 'Use a quantity above 0.'
  const fraction = text.trim().split('.')[1]?.replace(/0+$/, '') ?? ''
  if (fraction.length > decimals) {
    return decimals === 0 ? 'Use a whole number for this product.' : `Use at most ${decimals} decimal places.`
  }
  return null
}
