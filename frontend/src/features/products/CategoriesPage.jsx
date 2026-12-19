import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Tags } from 'lucide-react'
import { useState } from 'react'

import { BackLink } from '../../components/lists.jsx'
import { Alert, Button, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { can, useMe } from '../auth/session.js'
import { useCategories } from './categories.js'

export function CategoriesPage() {
  const { data: me } = useMe()
  const categories = useCategories()
  const editable = can(me, 'EDIT_CATALOG')

  return (
    <>
      <BackLink to="/products">Products</BackLink>
      <PageHeader title="Categories" description="Groups for your products, used to filter lists and reports." />
      {editable && <AddCategory />}
      <Card title="Your categories" className={editable ? 'mt-6' : ''}>
        {categories.isPending && <InlineLoader />}
        {categories.isError && <Alert tone="error">{categories.error.message}</Alert>}
        {categories.data?.length === 0 && <EmptyState icon={Tags} title="No categories yet" />}
        {categories.data?.length > 0 && (
          <ul className="-my-1 divide-y divide-line">
            {categories.data.map((c) => (
              <CategoryRow key={c.id} category={c} editable={editable} />
            ))}
          </ul>
        )}
      </Card>
    </>
  )
}

function AddCategory() {
  const queryClient = useQueryClient()
  const [name, setName] = useState('')
  const add = useMutation({
    mutationFn: () => api('/api/v1/categories', { method: 'POST', body: { name } }),
    onSuccess: () => {
      setName('')
      queryClient.invalidateQueries({ queryKey: ['categories'] })
    },
  })
  return (
    <Card title="Add a category">
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          add.mutate()
        }}
        className="flex flex-wrap items-end gap-3"
      >
        <label className="min-w-0 flex-1 text-sm font-medium">
          Name
          <input
            value={name}
            maxLength={60}
            onChange={(e) => setName(e.target.value)}
            aria-invalid={add.isError || undefined}
            className="mt-1.5 block h-11 w-full rounded-lg border border-line bg-surface px-3 font-normal"
          />
        </label>
        <Button type="submit" loading={add.isPending} disabled={!name.trim()}>
          Add category
        </Button>
      </form>
      {add.isError && (
        <Alert tone="error" className="mt-3">
          {add.error.fieldErrors?.[0]?.message ?? add.error.message}
        </Alert>
      )}
    </Card>
  )
}

function CategoryRow({ category, editable }) {
  const queryClient = useQueryClient()
  const [editing, setEditing] = useState(false)
  const [name, setName] = useState(category.name)
  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: ['categories'] })
    queryClient.invalidateQueries({ queryKey: ['products'] })
  }
  const rename = useMutation({
    mutationFn: () => api(`/api/v1/categories/${category.id}`, { method: 'PUT', body: { name } }),
    onSuccess: () => {
      setEditing(false)
      refresh()
    },
  })
  const remove = useMutation({
    mutationFn: () => api(`/api/v1/categories/${category.id}`, { method: 'DELETE' }),
    onSuccess: refresh,
  })
  const error = rename.error ?? remove.error

  return (
    <li className="py-3">
      <div className="flex flex-wrap items-center justify-between gap-3">
        {editing ? (
          <form
            noValidate
            onSubmit={(e) => {
              e.preventDefault()
              rename.mutate()
            }}
            className="flex flex-1 flex-wrap items-center gap-2"
          >
            <input
              aria-label={`New name for ${category.name}`}
              value={name}
              maxLength={60}
              onChange={(e) => setName(e.target.value)}
              className="h-10 min-w-0 flex-1 rounded-lg border border-line bg-surface px-3"
            />
            <Button type="submit" loading={rename.isPending} disabled={!name.trim()}>
              Save
            </Button>
            <Button variant="ghost" onClick={() => setEditing(false)}>
              Cancel
            </Button>
          </form>
        ) : (
          <p>
            <span className="font-medium">{category.name}</span>{' '}
            <span className="text-sm text-ink-soft">
              · {category.products} {category.products === 1 ? 'product' : 'products'}
            </span>
          </p>
        )}
        {editable && !editing && (
          <div className="flex gap-2">
            <Button variant="secondary" onClick={() => setEditing(true)} aria-label={`Rename ${category.name}`}>
              Rename
            </Button>
            <Button
              variant="danger"
              loading={remove.isPending}
              onClick={() => remove.mutate()}
              aria-label={`Delete ${category.name}`}
            >
              Delete
            </Button>
          </div>
        )}
      </div>
      {error && (
        <Alert tone="error" className="mt-2">
          {error.fieldErrors?.[0]?.message ?? error.message}
        </Alert>
      )}
    </li>
  )
}
