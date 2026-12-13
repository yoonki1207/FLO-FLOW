import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, expect, test, vi } from 'vitest'
import type { Cover, Release, Track } from '../api/releases.ts'
import ReleaseDetailPage from './ReleaseDetailPage.tsx'

const id = '88bf5119-2a98-4f1a-afc1-4926defa0d31'
const url = `/api/v1/releases/${id}`
const createdAt = '2026-12-10T11:41:22Z'
const cover: Cover = {
  status: 'SUCCEEDED',
  originalWidth: 1024,
  originalHeight: 1024,
  thumbnailUrl: `${url}/cover?size=150`,
  mediumUrl: `${url}/cover?size=500`,
  failureReason: null,
}
const track: Track = {
  id: 'track-1',
  discNumber: 1,
  sequenceNumber: 1,
  isrc: 'KRA402600001',
  displayTitle: '봄날',
  versionTitle: null,
  displayArtistName: '가수B',
  parentalWarningType: 'NOT_EXPLICIT',
  titleTrack: true,
  contributors: [{ role: 'LYRICIST', name: '김작사' }, { role: 'LYRICIST', name: '최작사' }],
  upload: {
    id: 'upload-1',
    filename: 'album-01.wav',
    size: 1024 * 1024,
    status: 'READY',
    failureReason: null,
    createdAt,
    transcode: { id: 'job-1', status: 'SUCCEEDED', masterPlaylistKey: 'master.m3u8' },
    playable: true,
  },
  playable: true,
}
const unavailable = { ...track, upload: { ...track.upload, playable: false }, playable: false }
const release: Release = {
  id,
  distributorId: 'distributor-1',
  distributorName: '봄유통',
  distributorReleaseId: 'A-1001',
  icpn: '8800000000017',
  releaseType: 'ALBUM',
  displayTitle: '사계',
  displayArtistName: '가수A',
  labelName: '봄레이블',
  genre: 'Ballad',
  releaseDate: '2026-03-01',
  originalReleaseDate: null,
  pLine: '℗ 2026 봄레이블',
  validityPeriod: { startDateTime: '2026-03-01T09:00:00Z', endDateTime: null },
  createdAt,
  cover,
  tracks: [track],
}

function renderPage(...responses: Response[]) {
  const fetchRelease = vi.fn()
  for (const response of responses) {
    fetchRelease.mockResolvedValueOnce(response)
  }
  vi.stubGlobal('fetch', fetchRelease)
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={[`/releases/${id}`]}>
        <Routes>
          <Route path="/releases/:id" element={<ReleaseDetailPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return fetchRelease
}

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

test('shows the delivered album and the credits and upload for an expanded track', async () => {
  const fetchRelease = renderPage(Response.json(release))
  expect(await screen.findByRole('heading', { name: '사계' })).toBeTruthy()
  expect(fetchRelease).toHaveBeenCalledWith(url)
  const image = screen.getByRole('img', { name: '사계 앨범 커버' })
  expect(image.getAttribute('src')).toBe(cover.mediumUrl)
  expect(image.getAttribute('srcset')).toBe(`${cover.thumbnailUrl} 150w, ${cover.mediumUrl} 500w`)
  expect(screen.getByText('가수A')).toBeTruthy()
  expect(screen.getByText('봄유통')).toBeTruthy()
  expect(screen.getByText('℗ 2026 봄레이블')).toBeTruthy()
  expect(screen.getByText(/종료일 없음/)).toBeTruthy()
  expect(screen.getByText('타이틀')).toBeTruthy()
  expect(screen.getByText('가수B')).toBeTruthy()
  fireEvent.click(screen.getByText('봄날'))
  expect(screen.getByText('김작사, 최작사')).toBeTruthy()
  expect(screen.getByText('KRA402600001')).toBeTruthy()
  expect(screen.getByRole('link', { name: /album-01.wav/ }).getAttribute('href')).toBe('/uploads/upload-1')
})

test('uses the server playback decision even after successful conversion on a coverless release', async () => {
  renderPage(Response.json({
    ...release,
    cover: null,
    tracks: [unavailable],
    validityPeriod: { startDateTime: '2026-03-01T09:00:00Z', endDateTime: '2026-11-01T09:00:00Z' },
  }))
  expect(await screen.findByText('커버 없음')).toBeTruthy()
  expect(screen.getByTitle('SUCCEEDED')).toBeTruthy()
  expect(screen.getByText('재생 불가')).toBeTruthy()
  expect(screen.queryByText('3초마다 자동 갱신')).toBeNull()
})

test.each(['REJECTED', 'FAILED'])('a %s cover leaves the audio available', async (status) => {
  renderPage(Response.json({
    ...release,
    cover: { status, failureReason: 'Cover conversion stopped.' },
  }))
  expect(await screen.findByRole('alert')).toHaveProperty('textContent', expect.stringContaining('Cover conversion stopped.'))
  expect(screen.getByText('재생 가능')).toBeTruthy()
  expect(screen.queryByRole('img')).toBeNull()
  expect(screen.queryByText('3초마다 자동 갱신')).toBeNull()
})

test('polls while the cover or audio is pending, then stops after the worker rejects the audio', async () => {
  vi.useFakeTimers()
  const pending = { ...unavailable, upload: { ...unavailable.upload, status: 'PENDING', transcode: null } }
  const rejected = { ...pending, upload: { ...pending.upload, status: 'REJECTED', failureReason: 'Not PCM.' } }
  const fetchRelease = renderPage(
    Response.json({ ...release, cover: { status: 'PENDING' } }),
    Response.json({ ...release, tracks: [pending] }),
    Response.json({ ...release, tracks: [rejected] }),
  )
  await act(() => vi.advanceTimersByTimeAsync(10))
  expect(screen.getByText('커버 변환 중')).toBeTruthy()
  expect(screen.getByText('3초마다 자동 갱신')).toBeTruthy()
  await act(() => vi.advanceTimersByTimeAsync(3000))
  expect(screen.getByTitle('PENDING')).toBeTruthy()
  await act(() => vi.advanceTimersByTimeAsync(3000))
  expect(screen.queryByText('3초마다 자동 갱신')).toBeNull()
  fireEvent.click(screen.getByText('봄날'))
  expect(screen.getByText('Not PCM.')).toBeTruthy()
  await act(() => vi.advanceTimersByTimeAsync(6000))
  expect(fetchRelease).toHaveBeenCalledTimes(3)
})

test('retries a failed image download without fetching the release again', async () => {
  const fetchRelease = renderPage(Response.json({
    ...release,
    cover: { ...cover, originalWidth: 300, originalHeight: 300 },
  }))
  fireEvent.error(await screen.findByRole('img'))
  expect(screen.queryByRole('img')).toBeNull()
  fireEvent.click(screen.getByRole('button', { name: '이미지 다시 불러오기' }))
  expect(screen.getByRole('img').getAttribute('srcset')).toBe(`${cover.thumbnailUrl} 150w, ${cover.mediumUrl} 300w`)
  expect(fetchRelease).toHaveBeenCalledTimes(1)
})

test('shows a missing album separately from a request failure', async () => {
  renderPage(new Response(null, { status: 404 }))
  expect(await screen.findByText('앨범을 찾을 수 없습니다.')).toBeTruthy()
})

test('retries an unavailable server and lets an operator refresh the finished release', async () => {
  renderPage(new Response(null, { status: 503 }), Response.json(release),
    Response.json({ ...release, tracks: [unavailable] }))
  expect(await screen.findByText('앨범 정보를 불러오지 못했습니다.')).toBeTruthy()
  fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))
  expect(await screen.findByText('재생 가능')).toBeTruthy()
  fireEvent.click(screen.getByRole('button', { name: '새로 고침' }))
  expect(await screen.findByText('재생 불가')).toBeTruthy()
})
