import { useQuery } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import { fetchRelease, type Cover, type Release, type Track } from '../api/releases.ts'
import { isFinished } from '../api/uploads.ts'
import { button } from '../components/button.ts'
import { formatBytes } from '../format.ts'

const koreanTime = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  dateStyle: 'medium',
  timeStyle: 'medium',
})

function hasPendingWork(release: Release) {
  return release.cover?.status === 'PENDING' || release.tracks.some(({ upload }) => !isFinished(upload))
}

function Field({ label, children, className }: { label: string; children: ReactNode; className?: string }) {
  return (
    <div className={className}>
      <dt className="mb-1 text-xs text-slate-500">{label}</dt>
      <dd className="text-sm font-medium">{children}</dd>
    </div>
  )
}

const coverStatus = {
  PENDING: '커버 변환 중',
  SUCCEEDED: '커버 변환 완료',
  REJECTED: '커버 거절',
  FAILED: '커버 변환 실패',
}

function CoverArt({ cover, title }: { cover: Cover | null; title: string }) {
  const [imageFailed, setImageFailed] = useState(false)
  // A small original is never enlarged by the worker. Advertise the actual image widths.
  const sources = cover?.thumbnailUrl && cover.mediumUrl && cover.originalWidth && cover.originalWidth > 150
    ? `${cover.thumbnailUrl} 150w, ${cover.mediumUrl} ${Math.min(cover.originalWidth, 500)}w`
    : undefined

  return (
    <figure className="w-32 sm:w-52">
      <div className="grid aspect-square place-items-center overflow-hidden rounded-xl bg-slate-100 shadow-sm ring-1 ring-slate-900/5">
        {cover?.mediumUrl && !imageFailed ? (
          <img
            src={cover.mediumUrl}
            srcSet={sources}
            sizes="(min-width: 40rem) 13rem, 8rem"
            alt={`${title} 앨범 커버`}
            className="size-full object-contain"
            onError={() => setImageFailed(true)}
          />
        ) : (
          <svg aria-hidden="true" viewBox="0 0 64 64" fill="none" stroke="currentColor" strokeWidth="2"
            className="w-1/2 text-slate-400">
            <circle cx="32" cy="32" r="28" />
            <circle cx="32" cy="32" r="8" />
            <circle cx="32" cy="32" r="2" />
            <path d="M10 32a22 22 0 0 1 22-22M16 32a16 16 0 0 1 16-16M54 32a22 22 0 0 1-22 22M48 32a16 16 0 0 1-16 16" />
          </svg>
        )}
      </div>
      <figcaption className="mt-2 text-center text-xs text-slate-500">
        <span title={cover?.status}>{cover ? coverStatus[cover.status] : '커버 없음'}</span>
        {cover?.originalWidth && cover.originalHeight && (
          <span className="block sm:inline">
            <span className="hidden sm:inline"> · </span>
            {cover.originalWidth} × {cover.originalHeight} px
          </span>
        )}
        {imageFailed && (
          <button type="button" className="mt-1 block w-full text-indigo-600 underline" onClick={() => setImageFailed(false)}>
            이미지 다시 불러오기
          </button>
        )}
      </figcaption>
    </figure>
  )
}

function AlbumSummary({ release }: { release: Release }) {
  return (
    <section className="grid grid-cols-[auto_1fr] items-center gap-x-5 gap-y-4 sm:gap-x-8">
      <div className="sm:row-span-2">
        <CoverArt key={release.id} cover={release.cover} title={release.displayTitle} />
      </div>
      <div className="sm:self-end">
        <p className="text-xs font-semibold text-indigo-600">
          {release.releaseType}
          {release.genre && <span className="ml-2 text-slate-500">{release.genre}</span>}
        </p>
        <h1 className="mt-2 text-2xl font-bold tracking-tight sm:text-4xl">{release.displayTitle}</h1>
        <p className="mt-1 text-base text-slate-600 sm:text-lg">{release.displayArtistName}</p>
      </div>
      <dl className="col-span-full grid grid-cols-2 gap-4 sm:col-span-1 sm:self-start">
        <Field label="발매일">{release.releaseDate}</Field>
        <Field label="레이블">{release.labelName}</Field>
        <Field label="유통사">{release.distributorName}</Field>
        <Field label="바코드 (UPC/EAN)">{release.icpn}</Field>
      </dl>
      {release.cover?.failureReason && (
        <p role="alert" className="col-span-full rounded-md bg-red-50 px-3 py-2 text-sm text-red-800">
          {coverStatus[release.cover.status]} · {release.cover.failureReason}
        </p>
      )}
    </section>
  )
}

const creditRoles = { LYRICIST: '작사', COMPOSER: '작곡', ARRANGER: '편곡' }
const checkLabels = { READY: '통과', REJECTED: '거절', FAILED: '실패', PENDING: '진행 중' }
const transcodeLabels = { SUCCEEDED: '완료', FAILED: '실패', QUEUED: '대기 중' }

function TrackDetails({ track }: { track: Track }) {
  const { upload, contributors } = track
  const failure = upload.failureReason ?? (
    upload.status === 'FAILED' ? '파일 검사에 실패했습니다.' :
    upload.transcode?.status === 'FAILED' ? '음원 변환에 실패했습니다.' : null
  )

  return (
    <div className="space-y-4 bg-slate-50 p-4 sm:pl-20">
      {failure && <p className="text-sm text-red-700">{failure}</p>}
      <dl className="grid gap-4 sm:grid-cols-3">
        <Field label="ISRC">{track.isrc}</Field>
        <Field label="원본 파일" className="sm:col-span-2">
          <Link className="text-indigo-600 hover:underline" to={`/uploads/${upload.id}`}>
            {upload.filename} · 업로드 상세 →
          </Link>
          <span className="ml-2 text-xs text-slate-500">{formatBytes(upload.size)}</span>
        </Field>
        {Object.entries(creditRoles).map(([role, label]) => {
          const names = contributors.filter((credit) => credit.role === role).map((credit) => credit.name)
          return names.length > 0 && <Field key={role} label={label}>{names.join(', ')}</Field>
        })}
        {!contributors.length && <Field label="크레딧">등록 정보 없음</Field>}
      </dl>
    </div>
  )
}

const trackColumns = 'sm:grid sm:grid-cols-[4rem_1fr_6rem_6rem_6rem_1.5rem] sm:items-center'

function TrackRow({ track }: { track: Track }) {
  const { upload } = track
  const transcode = upload.transcode?.status
  return (
    <details className="group border-b border-slate-200">
      <summary className={`${trackColumns} grid cursor-pointer list-none grid-cols-[3rem_1fr_1.5rem] items-center gap-y-2 py-3 text-sm hover:bg-slate-50 [&::-webkit-details-marker]:hidden`}>
        <span className="text-center text-xs tabular-nums text-slate-500">
          <span className="sr-only">디스크 </span>{track.discNumber} · <span className="sr-only">트랙 </span>{track.sequenceNumber}
        </span>
        <span>
          <span className="font-semibold">
            {track.displayTitle}{track.versionTitle && ` (${track.versionTitle})`}
          </span>
          {track.titleTrack && (
            <span className="ml-2 inline-block rounded bg-indigo-50 px-1.5 py-0.5 text-xs font-semibold text-indigo-700">타이틀</span>
          )}
          {track.parentalWarningType === 'EXPLICIT' && (
            <span className="ml-2 text-xs text-slate-500" title="EXPLICIT">청소년 유해</span>
          )}
          <span className="mt-0.5 block text-xs text-slate-500">{track.displayArtistName}</span>
        </span>
        <span className="col-span-2 col-start-2 flex flex-wrap gap-4 text-xs sm:contents">
          <span title={upload.status} className={upload.status === 'FAILED' || upload.status === 'REJECTED' ? 'text-red-700' : 'text-slate-600'}>
            <span className="sm:sr-only">검사 </span>{checkLabels[upload.status]}
          </span>
          <span title={transcode} className={transcode === 'FAILED' ? 'text-red-700' : 'text-slate-600'}>
            <span className="sm:sr-only">변환 </span>{transcode ? transcodeLabels[transcode] : '—'}
          </span>
          <span className={track.playable ? 'font-medium text-emerald-700' : 'text-slate-500'}>
            {track.playable ? '재생 가능' : '재생 불가'}
          </span>
        </span>
        <svg className="col-start-3 row-start-1 size-4 text-slate-500 group-open:rotate-180 sm:col-auto sm:row-auto"
          viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" aria-hidden="true">
          <path d="M3 6l5 5 5-5" />
        </svg>
      </summary>
      <TrackDetails track={track} />
    </details>
  )
}

function TrackList({ tracks }: { tracks: Track[] }) {
  return (
    <section className="my-8">
      <div className="mb-3 flex items-baseline justify-between">
        <h2 className="text-lg font-bold">수록곡 <span className="text-indigo-600">{tracks.length}</span></h2>
        <span className="text-sm text-slate-600">{tracks.filter((track) => track.playable).length}곡 재생 가능</span>
      </div>
      <div className={`${trackColumns} hidden border-y border-slate-200 bg-slate-50 py-2 text-xs text-slate-600`} aria-hidden="true">
        <span className="text-center">디스크 · 곡</span>
        <span>곡명 / 아티스트</span>
        <span>검사</span>
        <span>변환</span>
        <span>재생</span>
      </div>
      {tracks.map((track) => <TrackRow key={track.id} track={track} />)}
    </section>
  )
}

export default function ReleaseDetailPage() {
  const id = useParams().id!
  const { data: release, error, refetch, isFetching, isPending } = useQuery({
    queryKey: ['releases', id],
    queryFn: () => fetchRelease(id),
    retry: false,
    // A batch can be DONE while its accepted releases are still being processed.
    refetchInterval: ({ state }) => state.data && hasPendingWork(state.data) ? 3000 : false,
  })

  if (isPending) {
    return <p role="status">앨범을 불러오는 중…</p>
  }
  if (release === null) {
    return <p role="alert">앨범을 찾을 수 없습니다.</p>
  }

  const period = release?.validityPeriod
  return (
    <div className="text-slate-900 [overflow-wrap:anywhere]">
      <div className="mb-5 flex flex-wrap items-center gap-2">
        <p className="mr-auto text-sm font-semibold text-slate-600">앨범 상세</p>
        {release && hasPendingWork(release) && <span className="text-xs text-indigo-600">3초마다 자동 갱신</span>}
        <button type="button" className={button} onClick={() => refetch()} disabled={isFetching}>
          {error ? '다시 시도' : '새로 고침'}
        </button>
      </div>
      {error && <p role="alert" className="mb-4 text-sm text-red-700">앨범 정보를 불러오지 못했습니다.</p>}
      {release && period && (
        <>
          <AlbumSummary release={release} />
          <TrackList tracks={release.tracks} />
          <section>
            <h2 className="mb-3 text-lg font-bold">유통 및 권리 정보</h2>
            <dl className="grid gap-4 border-t border-slate-200 pt-4 sm:grid-cols-2">
              <Field label="스트리밍 허용 기간 (한국 시간)">
                {koreanTime.format(new Date(period.startDateTime))} ~ {period.endDateTime ? koreanTime.format(new Date(period.endDateTime)) : '종료일 없음'}
              </Field>
              <Field label="음반 권리자">{release.pLine || '등록 정보 없음'}</Field>
              <Field label="유통사 앨범 ID">{release.distributorReleaseId}</Field>
              {release.originalReleaseDate && <Field label="최초 발매일">{release.originalReleaseDate}</Field>}
            </dl>
          </section>
        </>
      )}
    </div>
  )
}
