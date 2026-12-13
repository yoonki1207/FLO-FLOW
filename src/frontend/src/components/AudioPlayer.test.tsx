import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, expect, test, vi } from 'vitest'
import AudioPlayer from './AudioPlayer.tsx'

const hls = vi.hoisted(() => ({
  supported: vi.fn(() => true),
  attach: vi.fn(),
  load: vi.fn(),
  destroy: vi.fn(),
  on: vi.fn(),
  level: vi.fn(),
  manualLevel: -1,
}))

vi.mock('hls.js/light', () => ({
  default: class {
    static isSupported = hls.supported
    static Events = { ERROR: 'error', MANIFEST_PARSED: 'manifest' }
    attachMedia = hls.attach
    loadSource = hls.load
    destroy = hls.destroy
    on = hls.on
    get manualLevel() { return hls.manualLevel }
    set currentLevel(value: number) {
      hls.manualLevel = value
      hls.level(value)
    }
  },
}))

afterEach(() => {
  hls.manualLevel = -1
  vi.restoreAllMocks()
})

const url = '/api/v1/uploads/track/playback/master.m3u8'

function emit(event: string, data: unknown) {
  const listener = hls.on.mock.calls.find(([name]) => name === event)![1]
  act(() => listener(event, data))
}

test('opens only the playback API, switches levels and releases the player on unmount', async () => {
  const view = render(<AudioPlayer uploadId="track" filename="song.wav" />)
  const audio = view.container.querySelector('audio')!
  await waitFor(() => expect(hls.load).toHaveBeenCalledWith(url))
  expect(hls.attach).toHaveBeenCalledWith(audio)
  expect(audio.autoplay).toBe(false)
  const play = screen.getByRole<HTMLButtonElement>('button', { name: '재생' })
  expect(play.disabled).toBe(true)

  emit('manifest', { levels: [{ url: ['64k/index.m3u8'] }, { url: ['128k/index.m3u8'] }] })
  expect(play.disabled).toBe(false)
  const quality = screen.getByRole('combobox', { name: '음질' })
  expect(screen.getByText('128 kbps')).toBeTruthy()
  fireEvent.change(quality, { target: { value: '1' } })
  expect(hls.level).toHaveBeenCalledWith(1)
  fireEvent.change(quality, { target: { value: '-1' } })
  expect(hls.level).toHaveBeenLastCalledWith(-1)
  expect(hls.load).toHaveBeenCalledTimes(1)

  view.unmount()
  expect(hls.destroy).toHaveBeenCalledTimes(1)
})

test('shows automatic quality only when hls.js drops the manual selection during recovery', async () => {
  render(<AudioPlayer uploadId="track" filename="song.wav" />)
  await waitFor(() => expect(hls.load).toHaveBeenCalledWith(url))
  emit('manifest', { levels: [{ url: ['64k/index.m3u8'] }, { url: ['128k/index.m3u8'] }] })
  const quality = screen.getByRole<HTMLSelectElement>('combobox', { name: '음질' })
  fireEvent.change(quality, { target: { value: '1' } })
  emit('error', { fatal: false, response: { code: 503 } })
  expect(quality.value).toBe('1')

  hls.manualLevel = -1
  emit('error', { fatal: false, response: { code: 404 } })
  expect(quality.value).toBe('-1')
  expect(screen.queryByRole('alert')).toBeNull()
  expect(hls.level).toHaveBeenCalledTimes(1)
  expect(hls.destroy).not.toHaveBeenCalled()
})

test('explains denied playback and creates a fresh player on retry', async () => {
  render(<AudioPlayer uploadId="track" filename="song.wav" />)
  await waitFor(() => expect(hls.load).toHaveBeenCalledWith(url))
  emit('error', { fatal: false })
  expect(screen.queryByRole('alert')).toBeNull()
  emit('error', { fatal: true, response: { code: 403 } })
  expect(screen.getByRole('alert').textContent).toContain('계약 기간')
  expect(hls.destroy).toHaveBeenCalledTimes(1)
  fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))
  await waitFor(() => expect(hls.load).toHaveBeenCalledTimes(2))
  expect(screen.queryByRole('alert')).toBeNull()
})

test.each([true, false])('restores the volume on retry with muted=%s', async (muted) => {
  const view = render(<AudioPlayer uploadId="track" filename="song.wav" />)
  await waitFor(() => expect(hls.load).toHaveBeenCalledWith(url))
  fireEvent.change(screen.getByLabelText('볼륨'), { target: { value: '0.1' } })
  if (muted) fireEvent.click(screen.getByRole('button', { name: '음소거' }))
  emit('error', { fatal: true, response: { code: 502 } })
  fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))
  await waitFor(() => expect(hls.load).toHaveBeenCalledTimes(2))

  const audio = view.container.querySelector('audio')!
  expect(audio.volume).toBe(0.1)
  expect(audio.muted).toBe(muted)
  expect(screen.getByRole<HTMLInputElement>('slider', { name: '볼륨' }).valueAsNumber).toBe(muted ? 0 : 0.1)
  if (muted) {
    fireEvent.click(screen.getByRole('button', { name: '음소거 해제' }))
    expect(audio.muted).toBe(false)
    expect(audio.volume).toBe(0.1)
  }
})

test('stops the record when playback fails before a pause event', async () => {
  const view = render(<AudioPlayer uploadId="track" filename="song.wav" />)
  await waitFor(() => expect(hls.load).toHaveBeenCalledWith(url))
  emit('manifest', { levels: [{ url: ['64k/index.m3u8'] }] })
  fireEvent.play(view.container.querySelector('audio')!)
  expect(view.container.querySelector('.record.spinning')).toBeTruthy()
  emit('error', { fatal: true, response: { code: 502 } })
  expect(view.container.querySelector('.record.spinning')).toBeNull()
})

test('controls native HLS playback and unloads the media when leaving', async () => {
  hls.supported.mockReturnValueOnce(false)
  vi.spyOn(HTMLMediaElement.prototype, 'canPlayType').mockReturnValue('probably')
  const view = render(<AudioPlayer uploadId="track" filename="song.wav" />)
  const audio = view.container.querySelector('audio')!
  const play = vi.spyOn(audio, 'play').mockResolvedValue()
  const pause = vi.spyOn(audio, 'pause').mockImplementation(() => {})
  const load = vi.spyOn(audio, 'load').mockImplementation(() => {})
  await waitFor(() => expect(audio.getAttribute('src')).toBe(url))
  expect(play).not.toHaveBeenCalled()
  expect(hls.load).not.toHaveBeenCalled()
  expect(screen.queryByRole('combobox')).toBeNull()

  // Native HLS may defer metadata until the user starts playback.
  expect(screen.getByRole('status').textContent).toContain('재생 준비 완료')
  expect(screen.getByRole<HTMLInputElement>('slider', { name: '재생 위치' }).disabled).toBe(true)
  expect(screen.getByRole<HTMLButtonElement>('button', { name: '10초 앞으로' }).disabled).toBe(true)
  expect(screen.getByRole<HTMLButtonElement>('button', { name: '10초 뒤로' }).disabled).toBe(true)
  fireEvent.click(screen.getByRole('button', { name: '재생' }))
  expect(play).toHaveBeenCalledTimes(1)
  Object.defineProperty(audio, 'paused', { value: false })
  fireEvent.play(audio)
  expect(screen.getByRole('status').textContent).toContain('재생 중')
  fireEvent.click(screen.getByRole('button', { name: '일시정지' }))
  expect(pause).toHaveBeenCalledTimes(1)
  Object.defineProperty(audio, 'duration', { value: 75 })
  fireEvent.durationChange(audio)
  fireEvent.change(screen.getByLabelText('재생 위치'), { target: { value: '68' } })
  expect(audio.currentTime).toBe(68)
  fireEvent.click(screen.getByRole('button', { name: '10초 앞으로' }))
  expect(audio.currentTime).toBe(75)
  fireEvent.click(screen.getByRole('button', { name: '10초 뒤로' }))
  expect(audio.currentTime).toBe(65)
  fireEvent.change(screen.getByLabelText('볼륨'), { target: { value: '0.4' } })
  expect(audio.volume).toBe(0.4)
  fireEvent.click(screen.getByRole('button', { name: '음소거' }))
  expect(audio.muted).toBe(true)
  view.unmount()
  expect(audio.hasAttribute('src')).toBe(false)
  expect(load).toHaveBeenCalledTimes(1)
})
