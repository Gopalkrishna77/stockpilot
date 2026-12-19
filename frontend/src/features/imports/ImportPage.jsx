import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Download } from 'lucide-react'
import { useState } from 'react'
import { useParams } from 'react-router'

import { BackLink, Pagination } from '../../components/lists.jsx'
import { Alert, Badge, Button, Card, InlineLoader, PageHeader, SelectField, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { DATE_FORMATS, IMPORT_TYPES, STATUSES } from './labels.js'

/** One import: match columns, check the rows, then commit; or look back at one already done. */
export function ImportPage() {
  const { id } = useParams()
  const batch = useQuery({ queryKey: ['import', id], queryFn: () => api(`/api/v1/imports/${id}`) })

  return (
    <>
      <BackLink to="/imports">Imports</BackLink>
      {batch.isPending ? (
        <InlineLoader />
      ) : batch.isError ? (
        <>
          <PageHeader title="Import" />
          <Alert tone="error">{batch.error.status === 404 ? 'This import doesn’t exist.' : batch.error.message}</Alert>
        </>
      ) : (
        <ImportDetail batch={batch.data} />
      )}
    </>
  )
}

function ImportDetail({ batch }) {
  const open = batch.status === 'UPLOADED' || batch.status === 'VALIDATED'
  const type = IMPORT_TYPES[batch.type]
  return (
    <>
      <PageHeader
        title={batch.fileName}
        description={
          <span className="inline-flex flex-wrap items-center gap-2">
            {type.label} · {batch.rowCount.toLocaleString()} rows · uploaded by {batch.createdBy},{' '}
            {formatDateTime(batch.createdAt)}
            <Badge tone={STATUSES[batch.status].tone}>{STATUSES[batch.status].label}</Badge>
          </span>
        }
      />
      {open && !batch.canAct && <Alert className="mb-6">Your role can look at this import but not continue it.</Alert>}
      {open && batch.canAct && <Mapping key={`${batch.id}-${batch.status}`} batch={batch} />}
      {batch.status !== 'UPLOADED' && <Results batch={batch} />}
    </>
  )
}

function Mapping({ batch }) {
  const queryClient = useQueryClient()
  const [mapping, setMapping] = useState(() => ({ ...(batch.mapping ?? batch.suggested) }))
  const [dateFormat, setDateFormat] = useState(batch.dateFormat ?? 'ISO')
  const [source, setSource] = useState(batch.source ?? '')
  const check = useMutation({
    mutationFn: () =>
      api(`/api/v1/imports/${batch.id}/validate`, {
        method: 'POST',
        body: {
          mapping: Object.fromEntries(Object.entries(mapping).filter(([, v]) => v)),
          dateFormat: batch.type === 'SALES' ? dateFormat : null,
          source: batch.type === 'SALES' ? source || null : null,
        },
      }),
    onSuccess: (result) => {
      queryClient.setQueryData(['import', batch.id], result)
      queryClient.invalidateQueries({ queryKey: ['import-errors', batch.id] })
      queryClient.invalidateQueries({ queryKey: ['imports'] })
    },
  })
  const fieldError = (name) => check.error?.fieldErrors?.find((f) => f.field === name)?.message

  return (
    <Card
      title={batch.status === 'UPLOADED' ? 'Match your columns' : 'Columns'}
      description="Choose which column holds each field. Suggestions come from your column names."
    >
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          check.mutate()
        }}
      >
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {batch.fields.map((f) => (
            <SelectField
              key={f.name}
              label={`${f.label}${f.required ? '' : ' (optional)'}`}
              value={mapping[f.name] ?? ''}
              error={fieldError(f.name)}
              onChange={(e) => setMapping((m) => ({ ...m, [f.name]: e.target.value }))}
            >
              <option value="">{f.required ? 'Choose a column' : 'Not in this file'}</option>
              {batch.headers
                .filter((h) => h)
                .map((h) => (
                  <option key={h} value={h}>
                    {h}
                  </option>
                ))}
            </SelectField>
          ))}
          {batch.type === 'SALES' && (
            <>
              <SelectField
                label="Dates are written as"
                value={dateFormat}
                onChange={(e) => setDateFormat(e.target.value)}
              >
                {DATE_FORMATS.map(([value, label]) => (
                  <option key={value} value={value}>
                    {label}
                  </option>
                ))}
              </SelectField>
              <TextField
                label="Where these figures came from (optional)"
                hint="Such as “Online shop” or “Till export”"
                value={source}
                maxLength={60}
                error={fieldError('source')}
                onChange={(e) => setSource(e.target.value)}
              />
            </>
          )}
        </div>

        <h3 className="mt-6 text-sm font-semibold">The first rows of your file</h3>
        <div className="-mx-5 mt-2 overflow-x-auto">
          <table className="w-full text-sm">
            <caption className="sr-only">The first rows of the file</caption>
            <thead className="border-y border-line bg-ground text-left">
              <tr>
                <th scope="col" className="px-5 py-2 font-medium text-ink-soft">
                  Row
                </th>
                {batch.headers.map((h, i) => (
                  <th key={i} scope="col" className="px-3 py-2 font-medium whitespace-nowrap">
                    {h || '(no name)'}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y divide-line">
              {batch.sample.map((row, r) => (
                <tr key={r}>
                  <td className="px-5 py-2 text-ink-soft tabular-nums">{r + 2}</td>
                  {batch.headers.map((_, c) => (
                    <td key={c} className="max-w-[16rem] truncate px-3 py-2 whitespace-nowrap">
                      {row[c] ?? ''}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>

        <div className="mt-5 flex flex-wrap items-center gap-3">
          <Button type="submit" loading={check.isPending}>
            {batch.status === 'UPLOADED' ? 'Check every row' : 'Check again'}
          </Button>
          <span className="text-sm text-ink-soft">Nothing is saved until you choose to import.</span>
        </div>
        {check.isError && !check.error.fieldErrors?.length && (
          <Alert tone="error" className="mt-3">
            {check.error.message}
          </Alert>
        )}
      </form>
    </Card>
  )
}

function Results({ batch }) {
  const queryClient = useQueryClient()
  const [page, setPage] = useState(0)
  const [skip, setSkip] = useState(false)
  const [confirmUndo, setConfirmUndo] = useState(false)
  const errors = useQuery({
    queryKey: ['import-errors', batch.id, page],
    queryFn: () => api(`/api/v1/imports/${batch.id}/errors?page=${page}&size=25`),
    placeholderData: keepPreviousData,
  })
  const done = (result) => {
    queryClient.setQueryData(['import', batch.id], result)
    for (const key of ['imports', 'products', 'categories', 'stock', 'sales']) {
      queryClient.invalidateQueries({ queryKey: [key] })
    }
  }
  const commit = useMutation({
    mutationFn: () => api(`/api/v1/imports/${batch.id}/commit`, { method: 'POST', body: { skipInvalid: skip } }),
    onSuccess: done,
  })
  const undo = useMutation({
    mutationFn: () => api(`/api/v1/imports/${batch.id}/undo`, { method: 'POST' }),
    onSuccess: (result) => {
      setConfirmUndo(false)
      done(result)
    },
  })
  const problems = batch.errorRows
  const undoEffect = {
    SALES: 'Its sales rows will be removed from the history.',
    OPENING_STOCK:
      'Its stock will be reversed in the ledger. This is refused if any of it has been shipped or moved since.',
    PRODUCTS: 'Its products will be archived (not deleted, in case they are already in use).',
  }[batch.type]

  return (
    <Card title="Results" className="mt-6">
      <dl className="grid gap-3 sm:grid-cols-3">
        <div className="rounded-lg border border-line px-4 py-3">
          <dt className="text-sm text-ink-soft">{batch.status === 'COMMITTED' ? 'Imported' : 'Ready to import'}</dt>
          <dd className="text-2xl font-semibold tabular-nums">{batch.validRows.toLocaleString()}</dd>
        </div>
        <div className="rounded-lg border border-line px-4 py-3">
          <dt className="text-sm text-ink-soft">
            {batch.status === 'COMMITTED' ? 'Skipped on purpose' : 'Rows with problems'}
          </dt>
          <dd className={`text-2xl font-semibold tabular-nums ${problems > 0 ? 'text-bad' : ''}`}>
            {(batch.status === 'COMMITTED' ? batch.skippedRows : problems).toLocaleString()}
          </dd>
        </div>
        <div className="rounded-lg border border-line px-4 py-3">
          <dt className="text-sm text-ink-soft">Of which duplicates</dt>
          <dd className="text-2xl font-semibold tabular-nums">{batch.duplicateRows.toLocaleString()}</dd>
        </div>
      </dl>

      {errors.data?.totalItems > 0 && (
        <>
          <div className="mt-6 flex flex-wrap items-center justify-between gap-3">
            <h3 className="font-semibold">Problems, row by row</h3>
            <a
              href={`/api/v1/imports/${batch.id}/errors.csv`}
              download
              className="inline-flex items-center gap-1.5 text-sm font-medium text-brand underline"
            >
              <Download aria-hidden="true" className="size-4" /> Download as CSV
            </a>
          </div>
          <div className="-mx-5 mt-2 overflow-x-auto">
            <table className="w-full min-w-[36rem] text-sm">
              <caption className="sr-only">Problems found in the file</caption>
              <thead className="border-y border-line text-left text-ink-soft">
                <tr>
                  <th scope="col" className="px-5 py-2 font-medium">
                    Row
                  </th>
                  <th scope="col" className="px-3 py-2 font-medium">
                    Field
                  </th>
                  <th scope="col" className="px-3 py-2 font-medium">
                    Value
                  </th>
                  <th scope="col" className="px-5 py-2 font-medium">
                    Problem
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-line">
                {errors.data.items.map((e, i) => (
                  <tr key={i}>
                    <td className="px-5 py-2 tabular-nums">{e.row}</td>
                    <td className="px-3 py-2">{e.field ?? '—'}</td>
                    <td className="max-w-[12rem] truncate px-3 py-2 font-mono text-xs">{e.value ?? ''}</td>
                    <td className="px-5 py-2">
                      {e.duplicate && (
                        <>
                          <Badge tone="wait">Duplicate</Badge>{' '}
                        </>
                      )}
                      {e.message}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <Pagination
            page={page}
            totalPages={errors.data.totalPages}
            totalItems={errors.data.totalItems}
            noun="problem"
            onChange={setPage}
          />
        </>
      )}

      {batch.status === 'VALIDATED' && batch.canAct && (
        <div className="mt-6 space-y-3 border-t border-line pt-5">
          {problems > 0 && (
            <label className="flex items-start gap-2 text-sm">
              <input
                type="checkbox"
                className="mt-0.5 size-4"
                checked={skip}
                onChange={(e) => setSkip(e.target.checked)}
              />
              <span>
                Skip the {problems.toLocaleString()} {problems === 1 ? 'row' : 'rows'} with problems and import the
                rest. The skipped rows are recorded with this import.
              </span>
            </label>
          )}
          <Button
            loading={commit.isPending}
            disabled={batch.validRows === 0 || (problems > 0 && !skip)}
            onClick={() => commit.mutate()}
          >
            Import {batch.validRows.toLocaleString()} {batch.validRows === 1 ? 'row' : 'rows'}
          </Button>
          {problems > 0 && !skip && (
            <p className="text-sm text-ink-soft">
              Fix the file and upload it again, or tick the box to skip those rows.
            </p>
          )}
          {commit.isError && <Alert tone="error">{commit.error.message}</Alert>}
        </div>
      )}

      {batch.status === 'COMMITTED' && (
        <div className="mt-6 border-t border-line pt-5">
          <p className="text-sm text-ink-soft">Imported {formatDateTime(batch.committedAt)}.</p>
          {batch.canAct && !confirmUndo && (
            <Button variant="secondary" className="mt-3" onClick={() => setConfirmUndo(true)}>
              Undo this import…
            </Button>
          )}
          {confirmUndo && (
            <div className="mt-3 rounded-lg border border-line bg-ground p-4">
              <p className="text-sm">{undoEffect}</p>
              <div className="mt-3 flex gap-2">
                <Button variant="danger" loading={undo.isPending} onClick={() => undo.mutate()}>
                  Undo the import
                </Button>
                <Button variant="ghost" onClick={() => setConfirmUndo(false)}>
                  Keep it
                </Button>
              </div>
              {undo.isError && (
                <Alert tone="error" className="mt-3">
                  {undo.error.message}
                </Alert>
              )}
            </div>
          )}
        </div>
      )}
      {batch.status === 'UNDONE' && (
        <p className="mt-6 border-t border-line pt-5 text-sm text-ink-soft">
          Undone {formatDateTime(batch.undoneAt)}. The same file can be imported again.
        </p>
      )}
    </Card>
  )
}
