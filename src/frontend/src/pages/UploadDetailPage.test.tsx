import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { expect, test, vi } from 'vitest'
import { fetchUpload, type Upload } from '../api/uploads.ts'
import UploadDetailPage from './UploadDetailPage.tsx'

vi.mock('../api/uploads.ts')

const pending: Upload = {
  id: '625f97c7-ffa3-4569-9251-7e573c16a80e',
  filename: 'pretty lies.wav',
  size: 54_840_000,
  status: 'PENDING',
  failureReason: null,
  createdAt: '2026-12-10T01:00:00Z',
  transcode: null,
}

function renderPage() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={[`/uploads/${pending.id}`]}>
        <Routes>
          <Route path="/uploads/:id" element={<UploadDetailPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

test('shows the check in progress and keeps asking', async () => {
  vi.mocked(fetchUpload).mockResolvedValue(pending)
  renderPage()

  expect(await screen.findByText('PENDING')).toBeTruthy()
  expect(screen.getByText('2초마다 자동으로 확인합니다')).toBeTruthy()
  expect(screen.queryByRole('button', { name: '재생' })).toBeNull()
  expect(fetchUpload).toHaveBeenCalledWith(pending.id)
})

test('offers playback once the latest transcode has succeeded', async () => {
  vi.mocked(fetchUpload).mockResolvedValue({
    ...pending,
    status: 'READY',
    transcode: { id: 'job', status: 'SUCCEEDED', masterPlaylistKey: 'hls/upload/job/master.m3u8' },
  })
  renderPage()

  expect(await screen.findByRole('button', { name: '재생' })).toBeTruthy()
  expect(screen.getByRole('slider', { name: '재생 위치' })).toBeTruthy()
  expect(screen.queryByText('2초마다 자동으로 확인합니다')).toBeNull()
})

test('shows why the worker rejected the file and stops asking', async () => {
  vi.mocked(fetchUpload).mockResolvedValue({
    ...pending,
    status: 'REJECTED',
    failureReason: 'The file has no audio stream.',
  })
  renderPage()

  expect(await screen.findByText('The file has no audio stream.')).toBeTruthy()
  expect(screen.queryByText('2초마다 자동으로 확인합니다')).toBeNull()
})
