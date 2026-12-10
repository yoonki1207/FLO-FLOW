import { useMutation } from '@tanstack/react-query'
import { useRef, useState, type DragEvent } from 'react'
import { useNavigate } from 'react-router'
import { uploadFile } from '../api/uploads.ts'
import { button, primaryButton } from '../components/button.ts'
import { formatBytes } from '../format.ts'

// The api accepts only these extensions, and files up to 1 GB
// (spring.servlet.multipart.max-file-size). It reads the whole request before it can reject
// a file, so checking here first spares the user that wait.
const MAX_BYTES = 1024 * 1024 * 1024

function problemWith(file: File): string | null {
  if (!/\.(wav|flac)$/i.test(file.name)) {
    return 'WAV나 FLAC 파일만 올릴 수 있습니다.'
  }
  if (file.size > MAX_BYTES) {
    return '1 GB보다 큰 파일은 올릴 수 없습니다.'
  }
  return null
}

export default function UploadPage() {
  const navigate = useNavigate()
  const picker = useRef<HTMLInputElement>(null)
  const [file, setFile] = useState<File | null>(null)
  const [dragging, setDragging] = useState(false)
  const [progress, setProgress] = useState({ sent: 0, total: 0 })

  const upload = useMutation({
    mutationFn: (chosen: File) => uploadFile(chosen, (sent, total) => setProgress({ sent, total })),
    // The api gave the upload an id, so its own page can follow the rest.
    onSuccess: (created) => navigate(`/uploads/${created.id}`),
  })

  function choose(chosen: File | undefined) {
    if (chosen) {
      setFile(chosen)
      // Clears the previous file's error.
      upload.reset()
    }
  }

  function drop(event: DragEvent) {
    // Without this the browser opens the dropped file itself.
    event.preventDefault()
    setDragging(false)
    choose(event.dataTransfer.files[0])
  }

  const problem = file ? problemWith(file) : null
  const percent = progress.total ? Math.round((progress.sent / progress.total) * 100) : 0

  return (
    <div className="max-w-xl">
      <h1 className="mb-4 text-2xl font-bold">파일 올리기</h1>

      {!upload.isPending && (
        <div
          onDragOver={(event) => {
            // Marks this box as a place that accepts drops.
            event.preventDefault()
            setDragging(true)
          }}
          onDragLeave={() => setDragging(false)}
          onDrop={drop}
          className={`rounded-lg border-2 border-dashed px-4 text-center ${file ? 'py-4' : 'py-8'} ${
            dragging ? 'border-indigo-600 bg-indigo-50' : 'border-slate-300 bg-slate-50'
          }`}
        >
          {file ? (
            <p className="text-xs text-slate-500">다른 파일을 끌어 놓으면 바뀝니다</p>
          ) : (
            <>
              <p className="text-3xl">♪</p>
              <p className="mt-1">오디오 파일을 여기로 끌어 놓거나</p>
              <button type="button" onClick={() => picker.current?.click()} className={`mt-2 ${button}`}>
                파일 고르기
              </button>
              <p className="mt-2 text-xs text-slate-500">WAV, FLAC · 최대 1 GB</p>
            </>
          )}
        </div>
      )}
      <input
        ref={picker}
        type="file"
        accept=".wav,.flac"
        hidden
        onChange={(event) => {
          choose(event.target.files?.[0])
          // Lets the same file be picked again, which would otherwise not count as a change.
          event.target.value = ''
        }}
      />

      {file && (
        <div className="mt-3 rounded-lg border border-slate-200 px-3 py-2.5">
          <p className="font-semibold">{file.name}</p>
          {upload.isPending ? (
            <>
              <div className="mt-2 h-2 overflow-hidden rounded-full bg-slate-200">
                <div className="h-full rounded-full bg-indigo-600" style={{ width: `${percent}%` }} />
              </div>
              <p className="mt-1 flex justify-between text-xs text-slate-500">
                <span>
                  {formatBytes(progress.sent)} / {formatBytes(progress.total)}
                </span>
                <span>{percent}%</span>
              </p>
            </>
          ) : (
            <p className="text-xs text-slate-500">{formatBytes(file.size)}</p>
          )}
        </div>
      )}

      {problem && <p className="mt-3 rounded-lg bg-red-50 px-3 py-2.5 text-sm text-red-900">{problem}</p>}
      {upload.error && (
        <div className="mt-3 rounded-lg bg-red-50 px-3 py-2.5 text-sm text-red-900">
          <p className="font-semibold">올리지 못했습니다.</p>
          <p className="font-mono text-xs">{upload.error.message}</p>
        </div>
      )}

      {file && (
        <div className="mt-3 flex justify-end gap-2">
          {upload.isPending ? (
            <button type="button" disabled className={button}>
              올리는 중…
            </button>
          ) : (
            <>
              <button type="button" onClick={() => picker.current?.click()} className={button}>
                다시 고르기
              </button>
              <button
                type="button"
                disabled={problem !== null}
                onClick={() => upload.mutate(file)}
                className={primaryButton}
              >
                올리기
              </button>
            </>
          )}
        </div>
      )}
    </div>
  )
}
