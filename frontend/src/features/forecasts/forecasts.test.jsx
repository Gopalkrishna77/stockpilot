import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { ForecastChart } from '../../components/charts.jsx'
import { percent, signedPercent } from './labels.js'

const rows = [
  { week: '2026-11-30', actual: 20, forecast: 18, low: null, high: null },
  { week: '2026-12-07', actual: 22, forecast: 21, low: null, high: null },
  { week: '2026-12-14', actual: null, forecast: 23, low: 19, high: 27 },
]

describe('forecast chart', () => {
  it('names its series and offers every value as a table, with future weeks marked as estimates', async () => {
    render(<ForecastChart title="Weekly demand" rows={rows} nowWeek="2026-12-07" format={(v) => `${v} case`} />)
    const figure = screen.getByRole('figure', { name: 'Weekly demand' })
    expect(within(figure).getByText('Actual sales')).toBeInTheDocument()
    expect(within(figure).getByText('Forecast')).toBeInTheDocument()
    expect(within(figure).getByText('80% range')).toBeInTheDocument()
    expect(within(figure).getByRole('img')).toHaveAccessibleName(/Show as table/)

    await userEvent.click(within(figure).getByRole('button', { name: 'Show as table' }))
    const table = within(figure).getByRole('table')
    const lines = within(table).getAllByRole('row')
    // Newest first: the future week, marked as an estimate, with its range.
    expect(lines[1]).toHaveTextContent('(estimate)')
    expect(lines[1]).toHaveTextContent('19 case to 27 case')
    expect(lines[2]).toHaveTextContent('22 case')
    expect(lines[2]).not.toHaveTextContent('(estimate)')
  })
})

describe('measures', () => {
  it('are shown as percentages with a real minus sign', () => {
    expect(percent('0.1234')).toBe('12.3%')
    expect(signedPercent('-0.05')).toBe('−5.0%')
    expect(signedPercent('0.02')).toBe('+2.0%')
    expect(percent(null)).toBe('—')
  })
})
