// These types mirror the api's UploadResponse and TranscodeJobResponse records
// (src/transcoder/api/.../dto). Change them together.

export type UploadStatus = 'PENDING' | 'READY' | 'REJECTED' | 'FAILED'

export type TranscodeJobStatus = 'QUEUED' | 'SUCCEEDED' | 'FAILED'

export type TranscodeJob = {
  id: string
  status: TranscodeJobStatus
  masterPlaylistKey: string | null
}

export type Upload = {
  id: string
  filename: string
  size: number
  status: UploadStatus
  failureReason: string | null
  createdAt: string
  transcode: TranscodeJob | null
  playable: boolean
}

/** A late verdict can still change a failed job, so keep manual refresh available. */
export function isFinished(upload: Upload): boolean {
  return (
    upload.status === 'REJECTED' ||
    upload.status === 'FAILED' ||
    upload.transcode?.status === 'SUCCEEDED' ||
    upload.transcode?.status === 'FAILED'
  )
}

export async function fetchUploads(): Promise<Upload[]> {
  const response = await fetch('/api/v1/uploads')
  // fetch only throws when no response arrives at all, so an error status has to be turned
  // into a thrown error here for TanStack Query to report it.
  if (!response.ok) {
    throw new Error(await errorMessage(response, 'GET /api/v1/uploads'))
  }
  return response.json()
}

export async function fetchUpload(id: string): Promise<Upload> {
  const response = await fetch(`/api/v1/uploads/${id}`)
  if (!response.ok) {
    throw new Error(await errorMessage(response, `GET /api/v1/uploads/${id}`))
  }
  return response.json()
}

/**
 * Sends one file to the api, reporting how many bytes have gone out so far. It uses
 * XMLHttpRequest because fetch cannot report the progress of a request body.
 */
export function uploadFile(file: File, onProgress: (sent: number, total: number) => void): Promise<Upload> {
  return new Promise((resolve, reject) => {
    const request = new XMLHttpRequest()
    request.open('POST', '/api/v1/uploads')
    // Parses the body as JSON, or leaves it null when it is not JSON.
    request.responseType = 'json'
    request.upload.onprogress = (event) => onProgress(event.loaded, event.total)
    request.onload = () => {
      if (request.status === 201) {
        resolve(request.response)
      } else {
        reject(new Error(request.response?.detail ?? `POST /api/v1/uploads failed with ${request.status}`))
      }
    }
    // Runs when no response arrives at all, for example when the dev server is down.
    request.onerror = () => reject(new Error('서버에 연결하지 못했습니다.'))

    const form = new FormData()
    form.append('file', file)
    request.send(form)
  })
}

/**
 * The api describes an error in the RFC 9457 format, whose detail field says why. A response
 * from something else, such as the dev server while the api is down, has no such body.
 */
async function errorMessage(response: Response, request: string): Promise<string> {
  const body = await response.json().catch(() => null)
  return body?.detail ?? `${request} failed with ${response.status}`
}
