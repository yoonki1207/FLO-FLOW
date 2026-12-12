import { useQuery } from '@tanstack/react-query'
import { Link, useParams } from 'react-router'
import { fetchUpload, type Upload } from '../api/uploads.ts'
import AudioPlayer from '../components/AudioPlayer.tsx'
import { button, primaryButton } from '../components/button.ts'
import { outsidePlaybackPeriod } from '../components/playback.ts'
import { formatBytes } from '../format.ts'

type StepState = 'done' | 'active' | 'failed' | 'waiting'

type Step = {
  label: string
  state: StepState
  /** The status value the api gave, shown next to the label. */
  tag?: string
  detail?: string
}

/**
 * Whether the upload has stopped moving on its own. FAILED can still change when a late
 * verdict or result arrives, which the refresh button picks up.
 */
function isFinished(upload: Upload): boolean {
  return (
    upload.status === 'REJECTED' ||
    upload.status === 'FAILED' ||
    upload.transcode?.status === 'SUCCEEDED' ||
    upload.transcode?.status === 'FAILED'
  )
}

function checkState(upload: Upload): StepState {
  switch (upload.status) {
    case 'PENDING':
      return 'active'
    case 'READY':
      return 'done'
    default:
      return 'failed'
  }
}

function transcodeState(upload: Upload): StepState {
  // The api starts a transcode job when the upload becomes READY, not before.
  if (upload.status !== 'READY') {
    return 'waiting'
  }
  switch (upload.transcode?.status) {
    case 'SUCCEEDED':
      return 'done'
    case 'FAILED':
      return 'failed'
    default:
      return 'active'
  }
}

function StepMark({ state, number }: { state: StepState; number: number }) {
  const base = 'grid size-6 flex-none place-items-center rounded-full border-2 text-xs font-bold'
  switch (state) {
    case 'done':
      return <span className={`${base} border-green-600 bg-green-600 text-white`}>✓</span>
    case 'failed':
      return <span className={`${base} border-red-600 bg-red-600 text-white`}>✕</span>
    case 'active':
      return (
        <span className={`${base} border-indigo-600`}>
          <span className="size-3 animate-spin rounded-full border-2 border-indigo-600 border-r-transparent" />
        </span>
      )
    default:
      return <span className={`${base} border-slate-200 text-slate-400`}>{number}</span>
  }
}

export default function UploadDetailPage() {
  // The route is /uploads/:id, so the id is always there.
  const id = useParams().id!
  const { data: upload, error, refetch, isFetching } = useQuery({
    queryKey: ['uploads', id],
    queryFn: () => fetchUpload(id),
    // Asks again every 2 seconds until the upload is finished.
    refetchInterval: (query) => (query.state.data && isFinished(query.state.data) ? false : 2000),
  })

  if (!upload) {
    return error ? <p className="text-red-600">{error.message}</p> : <p>불러오는 중…</p>
  }

  const steps: Step[] = [
    { label: '전송', state: 'done', detail: formatBytes(upload.size) },
    {
      label: '파일 검사',
      state: checkState(upload),
      tag: upload.status,
      detail:
        upload.status === 'PENDING' ? '오디오가 맞는지 worker가 확인하는 중' : upload.status === 'READY' ? '통과' : undefined,
    },
    {
      label: '변환',
      state: transcodeState(upload),
      tag: upload.transcode?.status,
      detail: 'AAC 64k · 128k · 256k HLS',
    },
  ]

  const transcode = upload.transcode
  const completed = transcode?.status === 'SUCCEEDED'
  return (
    <div className={completed ? '' : 'max-w-xl'}>
      {completed && (
        <div className="mb-5 flex flex-wrap items-center justify-between gap-2 text-sm text-slate-500">
          <Link to="/" className="flex items-center gap-1.5 font-medium text-slate-600 hover:text-indigo-600">
            <svg aria-hidden="true" viewBox="0 0 20 20" className="size-4" fill="none" stroke="currentColor" strokeWidth="1.8">
              <path d="M17 10H3m6-6-6 6 6 6" />
            </svg>
            목록으로
          </Link>
          <time className="text-xs" dateTime={upload.createdAt}>
            {new Date(upload.createdAt).toLocaleString('ko-KR', { dateStyle: 'medium', timeStyle: 'short' })} 업로드
          </time>
        </div>
      )}
      {completed && upload.playable ? (
        <AudioPlayer key={transcode.id} uploadId={upload.id} filename={upload.filename} />
      ) : (
        <h1 className="mb-4 text-2xl font-bold wrap-anywhere">{upload.filename}</h1>
      )}
      {completed && !upload.playable && (
        <p className="rounded-lg bg-amber-50 px-3 py-2.5 text-sm text-amber-900">{outsidePlaybackPeriod}</p>
      )}
      {completed && <h2 className="mt-8 mb-3 text-lg font-bold">처리 내역</h2>}

      <ol className={completed ? 'grid gap-3 border-t border-slate-200 pt-3 sm:grid-cols-[1fr_1.3fr_1.7fr]' : ''}>
        {steps.map((step, index) => (
          <li key={step.label} className="flex gap-2.5 py-2">
            <StepMark state={step.state} number={index + 1} />
            <div>
              <p className={step.state === 'waiting' ? 'text-slate-400' : 'font-semibold'}>
                {step.label}
                {step.tag && (
                  <span className="ml-1.5 rounded border border-slate-200 bg-slate-50 px-1.5 font-mono text-xs font-normal text-slate-500">
                    {step.tag}
                  </span>
                )}
              </p>
              {step.detail && <p className="text-xs text-slate-500">{step.detail}</p>}
            </div>
          </li>
        ))}
      </ol>

      {!isFinished(upload) && <p className="mt-2 text-xs text-slate-500">2초마다 자동으로 확인합니다</p>}

      {upload.status === 'REJECTED' && (
        <>
          <div className="mt-3 rounded-lg bg-red-50 px-3 py-2.5 text-sm text-red-900">
            <p className="font-semibold">오디오 파일로 받을 수 없습니다.</p>
            <p className="font-mono text-xs">{upload.failureReason}</p>
          </div>
          <div className="mt-3 flex justify-end">
            <Link to="/upload" className={primaryButton}>
              다른 파일 올리기
            </Link>
          </div>
        </>
      )}

      {(upload.status === 'FAILED' || upload.transcode?.status === 'FAILED') && (
        <>
          <p className="mt-3 rounded-lg bg-amber-50 px-3 py-2.5 text-sm text-amber-900">
            파일 문제가 아니라 서버가 여러 번 시도하다 멈춘 것입니다. 나중에 다시 확인해 보세요.
          </p>
          <div className="mt-3 flex justify-end">
            <button type="button" onClick={() => refetch()} disabled={isFetching} className={button}>
              새로 고침
            </button>
          </div>
        </>
      )}
    </div>
  )
}
