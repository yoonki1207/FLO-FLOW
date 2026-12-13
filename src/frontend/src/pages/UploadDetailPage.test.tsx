import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { expect, test, vi } from 'vitest'
import { fetchUpload, type Upload } from '../api/uploads.ts'
import { connectPlayback } from '../components/playback.ts'
import UploadDetailPage from './UploadDetailPage.tsx'

vi.mock(import('../api/uploads.ts'), async (original) => ({
  ...await original(),
  fetchUpload: vi.fn(),
}))
vi.mock('../components/playback.ts', async (importOriginal) => ({
  ...await importOriginal<typeof import('../components/playback.ts')>(),
  connectPlayback: vi.fn(() => ({ dispose: vi.fn(), setLevel: vi.fn() })),
}))

const pending: Upload = {
  id: '625f97c7-ffa3-4569-9251-7e573c16a80e',
  filename: 'pretty lies.wav',
  size: 54_840_000,
  status: 'PENDING',
  failureReason: null,
  createdAt: '2026-12-10T01:00:00Z',
  transcode: null,
  playable: false,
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

test('offers playback for a playable upload', async () => {
  vi.mocked(fetchUpload).mockResolvedValue({
    ...pending,
    status: 'READY',
    playable: true,
    transcode: { id: 'job', status: 'SUCCEEDED', masterPlaylistKey: 'hls/upload/job/master.m3u8' },
  })
  renderPage()

  expect(await screen.findByRole('button', { name: '재생' })).toBeTruthy()
  expect(connectPlayback).toHaveBeenCalledTimes(1)
  expect(screen.getByRole('slider', { name: '재생 위치' })).toBeTruthy()
  expect(screen.queryByText('2초마다 자동으로 확인합니다')).toBeNull()
})

test('shows the processing history without a player outside the playback period', async () => {
  vi.mocked(fetchUpload).mockResolvedValue({
    ...pending,
    status: 'READY',
    transcode: { id: 'job', status: 'SUCCEEDED', masterPlaylistKey: 'hls/upload/job/master.m3u8' },
    playable: false,
  })
  renderPage()

  expect(await screen.findByText('SUCCEEDED')).toBeTruthy()
  expect(screen.queryByRole('region', { name: '오디오 플레이어' })).toBeNull()
  expect(connectPlayback).not.toHaveBeenCalled()
  expect(screen.getByText(/계약 기간/)).toBeTruthy()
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
