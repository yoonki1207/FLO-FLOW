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
}

export async function fetchUploads(): Promise<Upload[]> {
  const response = await fetch('/api/v1/uploads')
  // fetch only throws when no response arrives at all, so an error status has to be turned
  // into a thrown error here for TanStack Query to report it.
  if (!response.ok) {
    throw new Error(`GET /api/v1/uploads failed with ${response.status}`)
  }
  return response.json()
}
