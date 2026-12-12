import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { expect, test, vi } from 'vitest'
import type { Upload } from '../api/uploads.ts'
import UploadListPage from './UploadListPage.tsx'

test('shows each upload the api returns', async () => {
  const uploads: Upload[] = [
    {
      id: 'b99fd9a2-8565-4feb-9562-a7fd0617dd86',
      filename: 'pretty lies.wav',
      size: 1234,
      status: 'READY',
      failureReason: null,
      createdAt: '2026-12-10T01:00:00Z',
      playable: true,
      transcode: {
        id: 'bf6f7b8f-8872-4c57-be71-0f2782259cd6',
        status: 'SUCCEEDED',
        masterPlaylistKey: 'hls/b99fd9a2-8565-4feb-9562-a7fd0617dd86/bf6f7b8f-8872-4c57-be71-0f2782259cd6/master.m3u8',
      },
    },
  ]
  uploads.push({ ...uploads[0], id: 'expired', filename: 'expired.wav', playable: false })
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json(uploads)))

  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <UploadListPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )

  expect(await screen.findByText('pretty lies.wav')).toBeTruthy()
  expect(screen.getByRole('link', { name: /재생 화면 열기/ }).getAttribute('href')).toBe(`/uploads/${uploads[0].id}`)
  expect(screen.getByRole('link', { name: 'expired.wav' }).getAttribute('href')).toBe('/uploads/expired')
  expect(screen.getAllByText('READY')).toHaveLength(2)
  expect(screen.getAllByText('SUCCEEDED')).toHaveLength(2)
})
