import { Link, useRouteError } from 'react-router'

import { AuditPage } from '../features/audit/AuditPage.jsx'
import { AcceptInvitePage } from '../features/auth/AcceptInvitePage.jsx'
import { RedirectIfSignedIn } from '../features/auth/AuthLayout.jsx'
import { LoginPage } from '../features/auth/LoginPage.jsx'
import { ForgotPasswordPage, ResetPasswordPage } from '../features/auth/PasswordResetPages.jsx'
import { RegisterPage } from '../features/auth/RegisterPage.jsx'
import { DashboardPage } from '../features/dashboard/DashboardPage.jsx'
import { EmailsPage } from '../features/emails/EmailsPage.jsx'
import { MailboxPage } from '../features/dev/MailboxPage.jsx'
import { RequireAuth } from '../features/shell/AppShell.jsx'
import { TeamPage } from '../features/team/TeamPage.jsx'
import { OrganizationPage } from '../features/settings/OrganizationPage.jsx'
import { CategoriesPage } from '../features/products/CategoriesPage.jsx'
import { ProductPage } from '../features/products/ProductPage.jsx'
import { ProductsPage } from '../features/products/ProductsPage.jsx'
import { SupplierPage } from '../features/suppliers/SupplierPage.jsx'
import { SuppliersPage } from '../features/suppliers/SuppliersPage.jsx'
import { WarehousePage } from '../features/warehouses/WarehousePage.jsx'
import { WarehousesPage } from '../features/warehouses/WarehousesPage.jsx'
import { MovementsPage } from '../features/stock/MovementsPage.jsx'
import { RecordMovementPage } from '../features/stock/RecordMovementPage.jsx'
import { ReservationsPage } from '../features/stock/ReservationsPage.jsx'
import { StockPage } from '../features/stock/StockPage.jsx'
import { ImportPage } from '../features/imports/ImportPage.jsx'
import { ImportsPage } from '../features/imports/ImportsPage.jsx'
import { NewImportPage } from '../features/imports/NewImportPage.jsx'
import { SalesPage } from '../features/sales/SalesPage.jsx'
import { ForecastRunPage } from '../features/forecasts/ForecastRunPage.jsx'
import { ForecastSeriesPage } from '../features/forecasts/ForecastSeriesPage.jsx'
import { ForecastsPage } from '../features/forecasts/ForecastsPage.jsx'
import { RecommendationPage } from '../features/reorder/RecommendationPage.jsx'
import { ReorderPage } from '../features/reorder/ReorderPage.jsx'
import { ReorderSettingsPage } from '../features/reorder/ReorderSettingsPage.jsx'
import { TransfersPage } from '../features/stock/TransfersPage.jsx'
import { PurchaseOrderFormPage } from '../features/purchasing/PurchaseOrderFormPage.jsx'
import { PurchaseOrderPage } from '../features/purchasing/PurchaseOrderPage.jsx'
import { PurchaseOrdersPage } from '../features/purchasing/PurchaseOrdersPage.jsx'
import { AnalyticsPage } from '../features/analytics/AnalyticsPage.jsx'
import { PageHeader } from '../components/ui.jsx'

const pages = [
  {
    element: <RedirectIfSignedIn />,
    children: [
      { path: '/login', element: <LoginPage /> },
      { path: '/register', element: <RegisterPage /> },
      { path: '/forgot-password', element: <ForgotPasswordPage /> },
    ],
  },
  { path: '/reset-password', element: <ResetPasswordPage /> },
  { path: '/invite', element: <AcceptInvitePage /> },
  { path: '/dev/mailbox', element: <MailboxPage /> },
  {
    path: '/',
    element: <RequireAuth />,
    children: [
      { index: true, element: <DashboardPage /> },
      { path: 'stock', element: <StockPage /> },
      { path: 'stock/movements', element: <MovementsPage /> },
      { path: 'stock/transfers', element: <TransfersPage /> },
      { path: 'stock/reservations', element: <ReservationsPage /> },
      { path: 'stock/record/:kind', element: <RecordMovementPage /> },
      { path: 'reorder', element: <ReorderPage /> },
      { path: 'reorder/settings', element: <ReorderSettingsPage /> },
      { path: 'reorder/:id', element: <RecommendationPage /> },
      { path: 'purchase-orders', element: <PurchaseOrdersPage /> },
      { path: 'purchase-orders/new', element: <PurchaseOrderFormPage /> },
      { path: 'purchase-orders/:id', element: <PurchaseOrderPage /> },
      { path: 'purchase-orders/:id/edit', element: <PurchaseOrderFormPage /> },
      { path: 'analytics', element: <AnalyticsPage /> },
      { path: 'forecasts', element: <ForecastsPage /> },
      { path: 'forecasts/series/:seriesId', element: <ForecastSeriesPage /> },
      { path: 'forecasts/:id', element: <ForecastRunPage /> },
      { path: 'sales', element: <SalesPage /> },
      { path: 'imports', element: <ImportsPage /> },
      { path: 'imports/new', element: <NewImportPage /> },
      { path: 'imports/:id', element: <ImportPage /> },
      { path: 'products', element: <ProductsPage /> },
      { path: 'products/new', element: <ProductPage /> },
      { path: 'products/categories', element: <CategoriesPage /> },
      { path: 'products/:id', element: <ProductPage /> },
      { path: 'suppliers', element: <SuppliersPage /> },
      { path: 'suppliers/new', element: <SupplierPage /> },
      { path: 'suppliers/:id', element: <SupplierPage /> },
      { path: 'warehouses', element: <WarehousesPage /> },
      { path: 'warehouses/new', element: <WarehousePage /> },
      { path: 'warehouses/:id', element: <WarehousePage /> },
      { path: 'settings/organization', element: <OrganizationPage /> },
      { path: 'settings/team', element: <TeamPage /> },
      { path: 'settings/audit', element: <AuditPage /> },
      { path: 'settings/emails', element: <EmailsPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]

/** Every page sits under one error boundary, so a crash shows a way out rather than a blank screen. */
export const routes = [{ errorElement: <RouteError />, children: pages }]

function RouteError() {
  const error = useRouteError()
  console.error(error)
  return (
    <div className="grid min-h-dvh place-items-center px-5 text-center">
      <div>
        <h1 className="text-2xl font-semibold">Something went wrong</h1>
        <p className="mt-2 text-ink-soft">Reload the page to try again. If it keeps happening, sign out and back in.</p>
        <a href="/" className="mt-6 inline-block font-medium text-brand underline">
          Go to the dashboard
        </a>
      </div>
    </div>
  )
}

function NotFoundPage() {
  return (
    <>
      <PageHeader title="Page not found" description="That page doesn’t exist, or it hasn’t been built yet." />
      <Link to="/" className="font-medium text-brand underline">
        Go to the dashboard
      </Link>
    </>
  )
}
