import type Hls from 'hls.js'

export const outsidePlaybackPeriod = '앨범 공개 기간이나 유통사 계약 기간이 아니어서 재생할 수 없습니다.'

function playbackError(status?: number) {
  switch (status) {
    case 403:
      return outsidePlaybackPeriod
    case 404:
      return '재생할 음원 파일을 찾을 수 없습니다.'
    case 409:
      return '변환이 완료된 후 다시 시도해 주세요.'
    default:
      return '음원을 불러오지 못했습니다. 연결 상태를 확인해 주세요.'
  }
}

type PlaybackEvents = {
  onReady: (bitrates: string[]) => void
  onLevelChange: (level: number) => void
  onError: (message: string) => void
}

/** Keep the HLS download and its cleanup tied to this particular audio element. */
export function connectPlayback(
  audio: HTMLAudioElement,
  uploadId: string,
  { onReady, onLevelChange, onError }: PlaybackEvents,
) {
  const url = `/api/v1/uploads/${uploadId}/playback/master.m3u8`
  let player: Hls | undefined
  let disposed = false

  async function connect() {
    const { default: Hls } = await import('hls.js/light')
    if (disposed) return

    if (Hls.isSupported()) {
      // The first segment is small even on a slow connection. Bound prefetch by seconds for audio.
      const hls = new Hls({ startLevel: 0, maxBufferLength: 30, maxMaxBufferLength: 30 })
      player = hls
      hls.on(Hls.Events.ERROR, (_, data) => {
        if (data.fatal) {
          onError(playbackError(data.response?.code))
        } else {
          // Recovery can switch a manual selection back to automatic (-1).
          onLevelChange(hls.manualLevel)
        }
      })
      // The worker names each directory by its AAC bitrate. BANDWIDTH also includes HLS overhead.
      hls.on(Hls.Events.MANIFEST_PARSED, (_, { levels }) => {
        onReady(levels.map((level) => level.url[0].split('/').at(-2)!.replace('k', ' kbps')))
      })
      hls.attachMedia(audio)
      hls.loadSource(url)
    } else if (audio.canPlayType('application/vnd.apple.mpegurl')) {
      audio.src = url
      // The browser can defer loading metadata until the first play() call.
      onReady([])
    } else {
      onError('이 브라우저는 HLS 재생을 지원하지 않습니다.')
    }
  }

  connect().catch(() => {
    if (!disposed) onError(playbackError())
  })

  return {
    setLevel(index: number) {
      if (!player) return
      player.currentLevel = index
      onLevelChange(player.manualLevel)
    },
    dispose() {
      disposed = true
      player?.destroy()
      if (audio.hasAttribute('src')) {
        audio.pause()
        audio.removeAttribute('src')
        audio.load()
      }
    },
  }
}
