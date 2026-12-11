import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { expect, test, vi } from 'vitest'
import type { IngestBatchSummary } from '../api/ingestBatches.ts'
import IngestBatchListPage from './IngestBatchListPage.tsx'

test('shows each batch the api returns, with a link to its releases', async () => {
  const batches: IngestBatchSummary[] = [
    {
      id: 'c0a5e9a6-6f0e-4bb5-9d0b-0d5e5c0f5a11',
      distributorId: '68638478-c8a9-497d-921a-8032f18844c8',
      distributorName: 'Sample Distributor S3',
      batchId: '20261210204106',
      status: 'DONE',
      reason: null,
      detectedAt: '2026-12-10T11:41:20Z',
      finishedAt: '2026-12-10T11:41:22Z',
      pending: 0,
      accepted: 7,
      rejected: 3,
      failed: 1,
    },
  ]
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json(batches)))

  // The page has a link in it, and a link only works inside a router. This one lives in
  // memory instead of the browser's address bar.
  const router = createMemoryRouter([{ path: '/ingest-batches', element: <IngestBatchListPage /> }], {
    initialEntries: ['/ingest-batches'],
  })
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )

  const link = await screen.findByRole('link', { name: '20261210204106' })
  expect(link.getAttribute('href')).toBe('/ingest-batches/c0a5e9a6-6f0e-4bb5-9d0b-0d5e5c0f5a11')
  expect(screen.getByText('Sample Distributor S3')).toBeTruthy()
  expect(screen.getByText('DONE')).toBeTruthy()
  // The counts of accepted, rejected, and failed release folders.
  expect(screen.getByText('7')).toBeTruthy()
  expect(screen.getByText('3')).toBeTruthy()
  expect(screen.getByText('1')).toBeTruthy()
})
