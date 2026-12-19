import { useQueryClient } from '@tanstack/react-query'
import { Download } from 'lucide-react'
import { useState } from 'react'
import { useNavigate } from 'react-router'

import { BackLink } from '../../components/lists.jsx'
import { Alert, Button, Card, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { can, useMe } from '../auth/session.js'
import { IMPORT_TYPES } from './labels.js'

/** Step 1: choose what to import and upload the file. Nothing is saved to your data yet. */
export function NewImportPage() {
  const { data: me } = useMe()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const allowed = Object.entries(IMPORT_TYPES).filter(([, t]) => !t.permission || can(me, t.permission))
  const [type, setType] = useState(allowed[0]?.[0] ?? 'SALES')
  const [file, setFile] = useState(null)
  const [error, setError] = useState(null)
  const [uploading, setUploading] = useState(false)

  async function upload(e) {
    e.preventDefault()
    setError(null)
    if (!file) {
      setError('Choose a CSV file.')
      return
    }
    const form = new FormData()
    form.append('type', type)
    form.append('file', file)
    setUploading(true)
    try {
      const batch = await api('/api/v1/imports', { method: 'POST', form })
      queryClient.invalidateQueries({ queryKey: ['imports'] })
      navigate(`/imports/${batch.id}`)
    } catch (err) {
      setError(err.message)
      setUploading(false)
    }
  }

  if (!can(me, 'RUN_IMPORTS')) {
    return (
      <Alert tone="error">
        Your role doesn’t allow imports. Ask an inventory manager, demand planner or the owner.
      </Alert>
    )
  }

  return (
    <>
      <BackLink to="/imports">Imports</BackLink>
      <PageHeader title="New import" description="Up to 5 MB and 50,000 rows, saved as CSV (UTF-8)." />
      <Card>
        <form onSubmit={upload} noValidate className="space-y-6">
          <fieldset>
            <legend className="font-medium">What are you importing?</legend>
            <div className="mt-3 grid gap-3 md:grid-cols-3">
              {allowed.map(([value, t]) => (
                <label
                  key={value}
                  className={`flex cursor-pointer flex-col gap-1 rounded-lg border p-4 text-sm ${type === value ? 'border-brand bg-brand/5' : 'border-line'}`}
                >
                  <span className="flex items-center gap-2 font-medium">
                    <input
                      type="radio"
                      name="type"
                      value={value}
                      checked={type === value}
                      onChange={() => setType(value)}
                    />
                    {t.label}
                  </span>
                  <span className="text-ink-soft">{t.description}</span>
                </label>
              ))}
            </div>
          </fieldset>
          <p className="text-sm">
            <a
              href={`/api/v1/imports/templates/${type.toLowerCase()}`}
              download
              className="inline-flex items-center gap-1.5 font-medium text-brand underline"
            >
              <Download aria-hidden="true" className="size-4" />
              Download the {IMPORT_TYPES[type].label.toLowerCase()} template
            </a>{' '}
            <span className="text-ink-soft">Your own column names are fine too; you’ll match them up next.</span>
          </p>
          <div>
            <label htmlFor="file" className="block font-medium">
              File
            </label>
            <input
              id="file"
              type="file"
              accept=".csv,text/csv"
              onChange={(e) => setFile(e.target.files?.[0] ?? null)}
              className="mt-2 block w-full text-sm file:mr-3 file:min-h-10 file:cursor-pointer file:rounded-lg file:border file:border-line file:bg-surface file:px-4 file:font-medium"
            />
          </div>
          {error && <Alert tone="error">{error}</Alert>}
          <Button type="submit" loading={uploading}>
            Upload and continue
          </Button>
        </form>
      </Card>
    </>
  )
}
