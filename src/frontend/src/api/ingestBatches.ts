// These types mirror the api's IngestBatchSummaryResponse, IngestBatchResponse and
// BatchAck.ReleaseResult records (src/transcoder/api/.../dto). Change them together.

export type IngestBatchStatus = 'PROCESSING' | 'DONE' | 'REJECTED'

export type IngestBatchReleaseStatus = 'PENDING' | 'ACCEPTED' | 'REJECTED' | 'FAILED'

export type IngestBatchSummary = {
  id: string
  distributorId: string
  distributorName: string
  batchId: string
  status: IngestBatchStatus
  reason: string | null
  detectedAt: string
  finishedAt: string | null
  pending: number
  accepted: number
  rejected: number
  failed: number
}

export type IngestBatchRelease = {
  folder: string
  status: IngestBatchReleaseStatus
  releaseId: string | null
  reason: string | null
}

export type IngestBatch = {
  id: string
  distributorId: string
  distributorName: string
  batchId: string
  status: IngestBatchStatus
  reason: string | null
  detectedAt: string
  finishedAt: string | null
  releases: IngestBatchRelease[]
}

export async function fetchIngestBatches(): Promise<IngestBatchSummary[]> {
  const response = await fetch('/api/v1/ingest-batches')
  // fetch only throws when no response arrives at all, so an error status has to be turned
  // into a thrown error here for TanStack Query to report it.
  if (!response.ok) {
    throw new Error(`GET /api/v1/ingest-batches failed with ${response.status}`)
  }
  return response.json()
}

export async function fetchIngestBatch(id: string): Promise<IngestBatch> {
  const response = await fetch(`/api/v1/ingest-batches/${id}`)
  if (!response.ok) {
    throw new Error(`GET /api/v1/ingest-batches/${id} failed with ${response.status}`)
  }
  return response.json()
}
