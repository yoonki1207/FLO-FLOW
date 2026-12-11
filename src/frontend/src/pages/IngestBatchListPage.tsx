import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { fetchIngestBatches } from '../api/ingestBatches.ts'

export default function IngestBatchListPage() {
  const { data: batches, isPending, error } = useQuery({
    queryKey: ['ingestBatches'],
    queryFn: fetchIngestBatches,
    // The api does not announce changes, so while a batch is still being taken in the list is
    // asked for again every 3 seconds. Once none is, the asking stops.
    refetchInterval: (query) =>
      query.state.data?.some((batch) => batch.status === 'PROCESSING') ? 3000 : false,
  })

  if (isPending) {
    return <p>불러오는 중…</p>
  }
  if (error) {
    return <p className="text-red-600">{error.message}</p>
  }

  return (
    <>
      <h1 className="mb-4 text-2xl font-bold">배치</h1>
      <table className="w-full text-left text-sm">
        <thead className="border-b">
          <tr>
            <th className="py-2">배치</th>
            <th>유통사</th>
            <th>상태</th>
            <th>접수</th>
            <th>거절</th>
            <th>실패</th>
            <th>대기</th>
            <th>발견한 시각</th>
          </tr>
        </thead>
        <tbody>
          {batches.map((batch) => (
            <tr key={batch.id} className="border-b">
              <td className="py-2">
                <Link to={`/ingest-batches/${batch.id}`} className="text-indigo-600 hover:underline">
                  {batch.batchId}
                </Link>
              </td>
              <td>{batch.distributorName}</td>
              <td>{batch.status}</td>
              <td>{batch.accepted}</td>
              <td>{batch.rejected}</td>
              <td>{batch.failed}</td>
              <td>{batch.pending}</td>
              <td>{new Date(batch.detectedAt).toLocaleString()}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  )
}
