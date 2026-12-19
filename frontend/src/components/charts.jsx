import { useEffect, useId, useRef, useState } from 'react'

/**
 * Small, dependency-free charts that follow the data-viz rules used across the app:
 * thin marks with 4px rounded ends from one baseline, a 2px gap between neighbouring bars,
 * recessive hairline grids, text in text colours (never the series colour), a legend for
 * two series, a hover tooltip, and a table view so nothing depends on colour or hover.
 */

/** Rounds an axis maximum up to a clean number: 1, 2, 2.5 or 5 times a power of ten. */
export function niceMax(value) {
  if (value <= 0) return 1
  const power = 10 ** Math.floor(Math.log10(value))
  const step = [1, 1.2, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10].find((m) => m * power >= value)
  return step * power
}

/** 0 / 1,000 / 2,000 under ten thousand; 10K / 20K and 1.2M above. */
export function compact(value) {
  if (Math.abs(value) < 10_000) return new Intl.NumberFormat().format(value)
  return new Intl.NumberFormat(undefined, { notation: 'compact', maximumFractionDigits: 1 }).format(value)
}

/**
 * The rendered width of an element. Charts draw at their real width, so text stays at its
 * real size on a phone instead of shrinking with a scaled-down picture.
 */
function useWidth(fallback) {
  const ref = useRef(null)
  const [width, setWidth] = useState(fallback)
  useEffect(() => {
    if (!ref.current || typeof ResizeObserver === 'undefined') return undefined
    const observer = new ResizeObserver(([entry]) => setWidth(Math.max(240, Math.round(entry.contentRect.width))))
    observer.observe(ref.current)
    return () => observer.disconnect()
  }, [])
  return [ref, width]
}

/** A column with a 4px rounded top and a square foot on the baseline. */
function columnPath(x, y, width, height) {
  if (height <= 0) return ''
  const r = Math.min(4, width / 2, height)
  const bottom = y + height
  return `M${x},${bottom}V${y + r}Q${x},${y} ${x + r},${y}H${x + width - r}Q${x + width},${y} ${x + width},${y + r}V${bottom}Z`
}

function TableToggle({ showTable, onToggle }) {
  return (
    <button type="button" onClick={onToggle} className="cursor-pointer text-sm font-medium text-brand underline">
      {showTable ? 'Show chart' : 'Show as table'}
    </button>
  )
}

/**
 * Columns over time for two series side by side, such as forecast and actual sales per week.
 * `values` are numbers for drawing only; `format` turns them back into display text.
 */
export function GroupedColumns({ title, categories, series, format, height = 220 }) {
  const [hover, setHover] = useState(null)
  const [showTable, setShowTable] = useState(false)
  const id = useId()
  const [box, width] = useWidth(640)
  const pad = { top: 12, right: 8, bottom: 26, left: 52 }
  const plotW = width - pad.left - pad.right
  const plotH = height - pad.top - pad.bottom
  const max = niceMax(Math.max(0, ...series.flatMap((s) => s.values)))
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((t) => t * max)
  const band = plotW / categories.length
  const barW = Math.min(24, (band - 8) / series.length - 2)
  const groupW = series.length * barW + (series.length - 1) * 2
  const y = (v) => pad.top + plotH - (v / max) * plotH

  return (
    <figure ref={box} aria-labelledby={`${id}-title`} className="mx-0 mt-0 mb-0">
      <figcaption className="mb-3 flex flex-wrap items-center justify-between gap-3">
        <span id={`${id}-title`} className="font-semibold">
          {title}
        </span>
        <span className="flex flex-wrap items-center gap-4 text-sm text-ink-soft">
          {series.map((s) => (
            <span key={s.name} className="flex items-center gap-1.5">
              <span aria-hidden="true" className="size-2.5 rounded-sm" style={{ background: s.color }} />
              {s.name}
            </span>
          ))}
          <TableToggle showTable={showTable} onToggle={() => setShowTable(!showTable)} />
        </span>
      </figcaption>

      {showTable ? (
        <div className="overflow-x-auto">
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-line text-left text-ink-soft">
                <th scope="col" className="py-2 font-medium">
                  Month
                </th>
                {series.map((s) => (
                  <th key={s.name} scope="col" className="py-2 text-right font-medium">
                    {s.name}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {categories.map((c, i) => (
                <tr key={c} className="border-b border-line">
                  <th scope="row" className="py-1.5 text-left font-normal">
                    {c}
                  </th>
                  {series.map((s) => (
                    <td key={s.name} className="py-1.5 text-right tabular-nums">
                      {s.labels[i]}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <div className="relative">
          <svg
            viewBox={`0 0 ${width} ${height}`}
            width={width}
            height={height}
            className="block max-w-full"
            role="img"
            aria-label={`${title}. Use "Show as table" for the values.`}
            onMouseLeave={() => setHover(null)}
          >
            {ticks.map((t) => (
              <g key={t}>
                <line x1={pad.left} x2={width - pad.right} y1={y(t)} y2={y(t)} stroke="var(--line)" strokeWidth="1" />
                <text x={pad.left - 8} y={y(t)} dy="0.32em" textAnchor="end" fontSize="11" fill="var(--ink-soft)">
                  {format.axis(t)}
                </text>
              </g>
            ))}
            {categories.map((c, i) => {
              const x0 = pad.left + i * band + (band - groupW) / 2
              // Thin out month labels when they would crowd; the latest month is always named.
              const every = Math.ceil(36 / band)
              const showLabel = (categories.length - 1 - i) % every === 0
              return (
                <g key={c}>
                  {hover === i && (
                    <rect x={pad.left + i * band} y={pad.top} width={band} height={plotH} fill="var(--ground)" />
                  )}
                  {series.map((s, k) => {
                    const v = s.values[i]
                    const top = y(v)
                    return (
                      <path
                        key={s.name}
                        d={columnPath(x0 + k * (barW + 2), top, barW, pad.top + plotH - top)}
                        fill={s.color}
                      />
                    )
                  })}
                  {showLabel && (
                    <text
                      x={pad.left + i * band + band / 2}
                      y={height - 8}
                      textAnchor="middle"
                      fontSize="11"
                      fill="var(--ink-soft)"
                    >
                      {c}
                    </text>
                  )}
                  {/* The hover target is the whole column of the month, larger than its bars. */}
                  <rect
                    x={pad.left + i * band}
                    y={pad.top}
                    width={band}
                    height={plotH}
                    fill="transparent"
                    onMouseEnter={() => setHover(i)}
                  />
                </g>
              )
            })}
            <line
              x1={pad.left}
              x2={width - pad.right}
              y1={pad.top + plotH}
              y2={pad.top + plotH}
              stroke="var(--ink-soft)"
              strokeWidth="1"
            />
          </svg>
          {hover !== null && (
            <div
              role="status"
              className="pointer-events-none absolute top-2 rounded-lg border border-line bg-surface px-3 py-2 text-sm shadow-md"
              style={
                hover < categories.length / 2
                  ? { left: `${((pad.left + (hover + 1) * band) / width) * 100}%` }
                  : { right: `${((width - pad.left - hover * band) / width) * 100}%` }
              }
            >
              <p className="font-medium">{categories[hover]}</p>
              {series.map((s) => (
                <p key={s.name} className="flex items-center justify-between gap-4">
                  <span className="flex items-center gap-1.5 text-ink-soft">
                    <span aria-hidden="true" className="size-2.5 rounded-sm" style={{ background: s.color }} />
                    {s.name}
                  </span>
                  <span className="tabular-nums">{s.labels[hover]}</span>
                </p>
              ))}
            </div>
          )}
        </div>
      )}
    </figure>
  )
}

/**
 * Horizontal bars for one series, such as amounts owed by age. Each bar's value sits at its
 * tip; no legend is needed for a single series.
 */
export function HorizontalBars({ title, rows }) {
  const [showTable, setShowTable] = useState(false)
  const id = useId()
  const max = Math.max(0, ...rows.map((r) => r.value)) || 1

  return (
    <figure aria-labelledby={`${id}-title`} className="mx-0 mt-0 mb-0">
      <figcaption className="mb-3 flex items-center justify-between gap-3">
        <span id={`${id}-title`} className="font-semibold">
          {title}
        </span>
        <TableToggle showTable={showTable} onToggle={() => setShowTable(!showTable)} />
      </figcaption>
      {showTable ? (
        <table className="w-full text-sm">
          <tbody>
            {rows.map((r) => (
              <tr key={r.label} className="border-b border-line">
                <th scope="row" className="py-1.5 text-left font-normal">
                  {r.label}
                </th>
                <td className="py-1.5 text-right tabular-nums">{r.display}</td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : (
        <ul className="space-y-2.5">
          {rows.map((r) => (
            <li
              key={r.label}
              className="grid grid-cols-[6.5rem_minmax(0,1fr)] items-center gap-3 text-sm"
              title={`${r.label}: ${r.display}`}
            >
              <span className="text-ink-soft">{r.label}</span>
              <span className="flex min-w-0 items-center gap-2">
                <span
                  aria-hidden="true"
                  className="h-4 shrink-0 rounded-r"
                  style={{
                    // Leave room after the longest bar so its value is never cut off.
                    width: r.value > 0 ? `max(4px, ${(r.value / max) * 55}%)` : '0',
                    background: r.color ?? 'var(--series-1)',
                  }}
                />
                <span className="whitespace-nowrap tabular-nums">{r.display}</span>
              </span>
            </li>
          ))}
        </ul>
      )}
    </figure>
  )
}
