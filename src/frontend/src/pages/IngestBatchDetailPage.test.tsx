import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { expect, test, vi } from 'vitest'
import type { IngestBatch } from '../api/ingestBatches.ts'
import IngestBatchDetailPage from './IngestBatchDetailPage.tsx'

test('shows what became of each release folder of the batch in the address', async () => {
  const batch: IngestBatch = {
    id: 'c0a5e9a6-6f0e-4bb5-9d0b-0d5e5c0f5a11',
    distributorId: '68638478-c8a9-497d-921a-8032f18844c8',
    distributorName: 'Sample Distributor S3',
    batchId: '20261210204106',
    status: 'DONE',
    reason: null,
    detectedAt: '2026-12-10T11:41:20Z',
    finishedAt: '2026-12-10T11:41:22Z',
    releases: [
      {
        folder: 'album',
        status: 'ACCEPTED',
        releaseId: '88bf5119-2a98-4f1a-afc1-4926defa0d31',
        reason: null,
      },
      {
        folder: 'one-file-short',
        status: 'REJECTED',
        releaseId: null,
        reason: 'soundRecordings[1].fileName names missing-02.wav, but no file with that name was sent.',
      },
    ],
  }
  const fetchBatch = vi.fn().mockResolvedValue(Response.json(batch))
  vi.stubGlobal('fetch', fetchBatch)

  // The page reads the batch's id from the address, so it needs a router with that address.
  const router = createMemoryRouter([{ path: '/ingest-batches/:id', element: <IngestBatchDetailPage /> }], {
    initialEntries: ['/ingest-batches/c0a5e9a6-6f0e-4bb5-9d0b-0d5e5c0f5a11'],
  })
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )

  expect(await screen.findByText('one-file-short')).toBeTruthy()
  expect(fetchBatch).toHaveBeenCalledWith('/api/v1/ingest-batches/c0a5e9a6-6f0e-4bb5-9d0b-0d5e5c0f5a11')
  expect(screen.getByText('album')).toBeTruthy()
  expect(screen.getByText('ACCEPTED')).toBeTruthy()
  const releaseLink = screen.getByRole('link', { name: /album 앨범 상세/ })
  expect(releaseLink.getAttribute('href')).toBe('/releases/88bf5119-2a98-4f1a-afc1-4926defa0d31')
  expect(screen.getByText('88bf5119-2a98-4f1a-afc1-4926defa0d31')).toBeTruthy()
  expect(screen.getAllByRole('link')).toHaveLength(1)
  expect(screen.getByText('REJECTED')).toBeTruthy()
  expect(
    screen.getByText('soundRecordings[1].fileName names missing-02.wav, but no file with that name was sent.'),
  ).toBeTruthy()
})
