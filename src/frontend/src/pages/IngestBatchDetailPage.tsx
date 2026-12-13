import { useQuery } from '@tanstack/react-query'
import { Link, useParams } from 'react-router'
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
      <table className="w-full text-left text-sm [overflow-wrap:anywhere] max-sm:block">
        <thead className="border-b max-sm:sr-only">
          <tr>
            <th className="py-2">앨범 폴더</th>
            <th>상태</th>
            <th>이유</th>
            <th>릴리스</th>
          </tr>
        </thead>
        <tbody className="max-sm:block">
          {batch.releases.map((release) => (
            <tr key={release.folder} className="border-b max-sm:grid max-sm:grid-cols-[1fr_auto] max-sm:gap-2 max-sm:py-3">
              <td className="pr-2 sm:py-2">{release.folder}</td>
              <td className="whitespace-nowrap sm:pr-2">{release.status}</td>
              <td className={release.reason ? 'col-span-full sm:pr-2' : 'max-sm:hidden'}>{release.reason ?? '-'}</td>
              <td className={release.releaseId ? 'col-span-full sm:py-2' : 'max-sm:hidden'}>
                {release.status === 'ACCEPTED' && release.releaseId ? (
                  <Link
                    to={`/releases/${release.releaseId}`}
                    aria-label={`${release.folder} 앨범 상세`}
                    className="whitespace-nowrap text-indigo-600 hover:underline"
                  >
                    앨범 상세 →
                    <span className="block whitespace-normal font-mono text-xs text-slate-500">
                      {release.releaseId}
                    </span>
                  </Link>
                ) : '-'}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  )
}
