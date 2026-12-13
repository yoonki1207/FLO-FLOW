import type { Upload } from './uploads.ts'

// These types mirror the api's ReleaseResponse and its cover and track records.
export type Cover = {
  status: 'PENDING' | 'SUCCEEDED' | 'REJECTED' | 'FAILED'
  originalWidth: number | null
  originalHeight: number | null
  thumbnailUrl: string | null
  mediumUrl: string | null
  failureReason: string | null
}

export type Track = {
  id: string
  discNumber: number
  sequenceNumber: number
  isrc: string
  displayTitle: string
  versionTitle: string | null
  displayArtistName: string
  parentalWarningType: 'EXPLICIT' | 'NOT_EXPLICIT'
  titleTrack: boolean
  contributors: { role: 'LYRICIST' | 'COMPOSER' | 'ARRANGER'; name: string }[]
  upload: Upload
  playable: boolean
}

export type Release = {
  id: string
  distributorId: string
  distributorName: string
  distributorReleaseId: string
  icpn: string
  releaseType: 'SINGLE' | 'EP' | 'ALBUM' | 'COMPILATION'
  displayTitle: string
  displayArtistName: string
  labelName: string
  genre: string | null
  releaseDate: string
  originalReleaseDate: string | null
  pLine: string | null
  validityPeriod: { startDateTime: string; endDateTime: string | null }
  createdAt: string
  cover: Cover | null
  tracks: Track[]
}

export async function fetchRelease(id: string): Promise<Release | null> {
  const response = await fetch(`/api/v1/releases/${encodeURIComponent(id)}`)
  if (response.status === 404) {
    return null
  }
  if (!response.ok) {
    throw new Error(`GET /api/v1/releases/${id} failed with ${response.status}`)
  }
  return response.json()
}
