import { useQuery } from '@tanstack/react-query'
import { useParams } from 'react-router'
import { fetchIngestBatch } from '../api/ingestBatches.ts'

export default function IngestBatchDetailPage() {
  // This screen is only shown for /ingest-batches/:id, so the address always has an id.
  const id = useParams().id!
  const { data: batch, isPending, error } = useQuery({
    queryKey: ['ingestBatches', id],
    queryFn: () => fetchIngestBatch(id),
    // Asked for again every 3 seconds until the batch is no longer being taken in.
    refetchInterval: (query) => (query.state.data?.status === 'PROCESSING' ? 3000 : false),
  })

  if (isPending) {
    return <p>불러오는 중…</p>
  }
  if (error) {
    return <p className="text-red-600">{error.message}</p>
  }

  return (
    <>
      <h1 className="mb-4 text-2xl font-bold">배치 {batch.batchId}</h1>
      <p className="mb-4 text-sm">
        {batch.distributorName} · {batch.status} · {new Date(batch.detectedAt).toLocaleString()}
      </p>
      {/* Only a batch whose signal file could not be used has a reason of its own. */}
      {batch.reason && <p className="mb-4 text-sm text-red-600">{batch.reason}</p>}
      <table className="w-full text-left text-sm">
        <thead className="border-b">
          <tr>
            <th className="py-2">앨범 폴더</th>
            <th>상태</th>
            <th>이유</th>
            <th>릴리스 id</th>
          </tr>
        </thead>
        <tbody>
          {batch.releases.map((release) => (
            <tr key={release.folder} className="border-b">
              <td className="py-2">{release.folder}</td>
              <td>{release.status}</td>
              <td>{release.reason ?? '-'}</td>
              <td>{release.releaseId ?? '-'}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  )
}
