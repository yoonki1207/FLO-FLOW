import { useCallback, useRef, useState, type RefObject } from 'react'
import { connectPlayback } from './playback.ts'
import './player.css'

function time(seconds: number) {
  const minutes = Math.floor(seconds / 60)
  return `${minutes}:${String(Math.floor(seconds % 60)).padStart(2, '0')}`
}

function SkipIcon({ forward = false }: { forward?: boolean }) {
  return (
    <svg aria-hidden="true" viewBox="0 0 28 28" className="size-7" fill="none" stroke="currentColor">
      <path
        d="M6 8a10 10 0 1 1-1.8 8M6 3v5h5"
        transform={forward ? 'translate(28 0) scale(-1 1)' : undefined}
        strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"
      />
      <text x="14" y="18" textAnchor="middle" fontSize="10" fontWeight="700" fill="currentColor" stroke="none">10</text>
    </svg>
  )
}

type Props = { uploadId: string; filename: string }
type Sound = { volume: number; muted: boolean }

export default function AudioPlayer(props: Props) {
  const [attempt, setAttempt] = useState(0)
  const sound = useRef<Sound>({ volume: 1, muted: false })
  return <Player key={attempt} {...props} sound={sound} retry={() => setAttempt(attempt + 1)} />
}

function Player({ uploadId, filename, sound, retry }: Props & { sound: RefObject<Sound>; retry: () => void }) {
  const audio = useRef<HTMLAudioElement | null>(null)
  const connection = useRef<ReturnType<typeof connectPlayback> | null>(null)
  const [error, setError] = useState('')
  const [sourceReady, setSourceReady] = useState(false)
  const [bitrates, setBitrates] = useState<string[]>([])
  const [selectedLevel, setSelectedLevel] = useState(-1)
  const [duration, setDuration] = useState(0)
  const [position, setPosition] = useState(0)
  const [playing, setPlaying] = useState(false)
  const [waiting, setWaiting] = useState(false)
  const [volume, setVolume] = useState(1)

  const attach = useCallback((element: HTMLAudioElement) => {
    audio.current = element
    element.volume = sound.current.volume
    element.muted = sound.current.muted
    setVolume(element.muted ? 0 : element.volume)
    const stream = connectPlayback(element, uploadId, {
      onReady(levels) {
        setBitrates(levels)
        setSourceReady(true)
      },
      onLevelChange: setSelectedLevel,
      onError: setError,
    })
    connection.current = stream
    return () => {
      // Retry replaces the audio element. Save its actual volume even when muted.
      sound.current = { volume: element.volume, muted: element.muted }
      audio.current = null
      connection.current = null
      stream.dispose()
    }
  }, [uploadId, sound])

  function togglePlayback() {
    const element = audio.current!
    if (!element.paused) {
      element.pause()
      return
    }
    element.play().catch((reason) => {
      if (reason.name !== 'AbortError') setError('재생을 시작하지 못했습니다.')
    })
  }

  function seek(seconds: number) {
    const next = Math.max(0, Math.min(duration, seconds))
    audio.current!.currentTime = next
    setPosition(next)
  }

  function changeVolume(value: number) {
    const element = audio.current!
    element.muted = false
    element.volume = value
  }

  function playbackStatus() {
    if (error) return '재생 불가'
    if (!sourceReady || (playing && waiting)) return '불러오는 중…'
    if (playing) return '재생 중'
    if (duration > 0 && position >= duration) return '재생 완료'
    return position > 0 ? '일시정지' : '재생 준비 완료'
  }

  return (
    <section aria-label="오디오 플레이어" className="player grid items-center gap-7 rounded-2xl p-6 text-white sm:grid-cols-[35%_1fr] sm:gap-9 sm:p-9">
      <div className="record-sleeve" aria-hidden="true">
        <div className={playing && !waiting && !error ? 'record spinning' : 'record'} />
        <img src="/sleeve.svg" alt="" />
      </div>
      <div className="min-w-0">
        <div className="flex items-center justify-between gap-2 text-xs font-medium">
          <span role="status" className="flex items-center gap-2 text-indigo-200">
            <svg aria-hidden="true" viewBox="0 0 20 20" className="size-5" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
              <path d="M2 8v4M6 4v12M10 2v16M14 6v8M18 8v4" />
            </svg>
            {playbackStatus()}
          </span>
          {!error && bitrates.length > 0 && (
            <label className="relative flex items-center gap-1.5 text-slate-200">
              음질
              <select
                aria-label="음질"
                className="cursor-pointer appearance-none rounded-md border border-white/25 bg-white/10 py-1.5 pr-6 pl-2.5 text-white hover:bg-white/20"
                value={selectedLevel}
                onChange={(event) => connection.current?.setLevel(Number(event.target.value))}
              >
                <option value="-1">자동</option>
                {bitrates.map((label, index) => <option key={label} value={index}>{label}</option>)}
              </select>
              <svg aria-hidden="true" className="pointer-events-none absolute right-2 size-3" viewBox="0 0 12 12">
                <path d="m2 4 4 4 4-4" fill="none" stroke="currentColor" strokeWidth="1.5" />
              </svg>
            </label>
          )}
        </div>
        <h1 className="mt-4 mb-6 text-2xl leading-tight font-bold tracking-tight wrap-anywhere sm:text-3xl">{filename}</h1>
        {error ? (
          <div role="alert" className="text-sm">
            <p className="text-rose-100">{error}</p>
            <button type="button" onClick={retry} className="mt-4 cursor-pointer rounded-lg bg-white px-4 py-2 font-semibold text-slate-900">
              다시 시도
            </button>
          </div>
        ) : (
          <>
            <audio
              ref={attach}
              preload="metadata"
              onDurationChange={({ currentTarget }) => setDuration(Number.isFinite(currentTarget.duration) ? currentTarget.duration : 0)}
              onTimeUpdate={({ currentTarget }) => setPosition(currentTarget.currentTime)}
              onPlay={() => setPlaying(true)}
              onPlaying={() => setWaiting(false)}
              onWaiting={() => setWaiting(true)}
              onPause={() => setPlaying(false)}
              onEnded={() => setPlaying(false)}
              onVolumeChange={({ currentTarget }) => setVolume(currentTarget.muted ? 0 : currentTarget.volume)}
              onError={() => setError('음원을 재생할 수 없습니다. 잠시 후 다시 시도해 주세요.')}
            />
            <input
              aria-label="재생 위치"
              type="range" min="0" max={duration} step="0.1" value={position} disabled={!duration}
              aria-valuetext={`${time(position)} / ${time(duration)}`}
              onChange={(event) => seek(event.target.valueAsNumber)}
              className="player-range w-full"
              style={{ backgroundSize: `${duration ? (position / duration) * 100 : 0}% 4px, 100% 4px` }}
            />
            <div className="flex justify-between text-xs tabular-nums text-slate-300">
              <span>{time(position)}</span>
              <span>{duration ? time(duration) : '–:––'}</span>
            </div>
            <div className="mt-4 flex items-center justify-between gap-2">
              <div className="flex items-center gap-1 sm:gap-3">
                <button type="button" className="player-icon" aria-label="10초 뒤로" disabled={!duration} onClick={() => seek(position - 10)}>
                  <SkipIcon />
                </button>
                <button type="button" aria-label={playing ? '일시정지' : '재생'} disabled={!sourceReady} onClick={togglePlayback}
                  className="grid size-13 cursor-pointer place-items-center rounded-full bg-white text-indigo-950 transition hover:bg-indigo-100 disabled:opacity-60 sm:size-14">
                  <svg aria-hidden="true" viewBox="0 0 24 24" className="size-7" fill="currentColor">
                    <path d={playing ? 'M5 4h5v16H5zm9 0h5v16h-5z' : 'M7 3.5v17L21 12z'} />
                  </svg>
                </button>
                <button type="button" className="player-icon" aria-label="10초 앞으로" disabled={!duration} onClick={() => seek(position + 10)}>
                  <SkipIcon forward />
                </button>
              </div>
              <div className="flex items-center">
                <button type="button" aria-label={volume ? '음소거' : '음소거 해제'} className="player-icon"
                  onClick={() => {
                    const element = audio.current!
                    if (!element.volume) changeVolume(1)
                    else element.muted = !element.muted
                  }}>
                  <svg aria-hidden="true" viewBox="0 0 24 24" className="size-5" stroke="currentColor" strokeWidth="1.8" fill="none" strokeLinecap="round" strokeLinejoin="round">
                    <path d="M3 9h4l5-4v14l-5-4H3z" />
                    <path d={volume ? 'M16 8a6 6 0 0 1 0 8m3-11a10 10 0 0 1 0 14' : 'm16 9 6 6m0-6-6 6'} />
                  </svg>
                </button>
                <input type="range" min="0" max="1" step="0.01" aria-label="볼륨"
                  className="player-range volume-range w-14 sm:w-20 lg:w-24" value={volume}
                  aria-valuetext={`${Math.round(volume * 100)}%`}
                  onChange={(event) => changeVolume(event.target.valueAsNumber)}
                  style={{ backgroundSize: `${volume * 100}% 4px, 100% 4px` }}
                />
              </div>
            </div>
          </>
        )}
      </div>
    </section>
  )
}
