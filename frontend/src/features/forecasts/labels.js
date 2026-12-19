export const METHODS = {
  AUTO: { label: 'Auto', description: 'Tests every method that fits each item and keeps the most accurate.' },
  MOVING_AVERAGE: {
    label: 'Moving average',
    description: 'The average of the last 4, 8 or 13 weeks. For steady items.',
  },
  SES: { label: 'Exponential smoothing', description: 'Weighs recent weeks most. For steady items that drift.' },
  HOLT_WINTERS: {
    label: 'Holt-Winters',
    description: 'Follows a yearly pattern and a trend. Needs two years of history.',
  },
  CROSTON: { label: 'Croston (SBA)', description: 'For items that sell in some weeks only.' },
}

export const MEASURES = {
  mae: { label: 'MAE', description: 'Mean absolute error: how far off a week’s forecast was, on average, in units.' },
  rmse: {
    label: 'RMSE',
    description: 'Root mean squared error: like MAE, but big misses count more. Sets the width of the range.',
  },
  wape: {
    label: 'WAPE',
    description: 'Weighted absolute percentage error: total miss ÷ total sold. Lower is better; 0% is perfect.',
  },
  bias: {
    label: 'Bias',
    description: 'Total (forecast − actual) ÷ total sold. Above zero means forecasts ran high; below, low.',
  },
}

export function percent(value) {
  if (value === null || value === undefined) return '—'
  return `${(Number(value) * 100).toFixed(1)}%`
}

export function signedPercent(value) {
  if (value === null || value === undefined) return '—'
  const n = Number(value) * 100
  return `${n > 0 ? '+' : n < 0 ? '−' : ''}${Math.abs(n).toFixed(1)}%`
}
