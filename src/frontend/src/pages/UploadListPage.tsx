import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { fetchUploads } from '../api/uploads.ts'

export default function UploadListPage() {
  const { data: uploads, isPending, error } = useQuery({
    queryKey: ['uploads'],
    queryFn: fetchUploads,
  })

  if (isPending) {
    return <p>불러오는 중…</p>
  }
  if (error) {
    return <p className="text-red-600">{error.message}</p>
  }

  return (
    <>
      <h1 className="mb-4 text-2xl font-bold">업로드</h1>
      <table className="w-full text-left text-sm">
        <thead className="border-b">
          <tr>
            <th className="py-2">파일 이름</th>
            <th>크기</th>
            <th>검사</th>
            <th>변환</th>
            <th>올린 시각</th>
          </tr>
        </thead>
        <tbody>
          {uploads.map((upload) => (
            <tr key={upload.id} className="border-b">
              <td className="py-2">
                <Link to={`/uploads/${upload.id}`} className="text-indigo-600 hover:underline">
                  {upload.filename}
                </Link>
              </td>
              <td>{upload.size.toLocaleString()} bytes</td>
              <td>{upload.status}</td>
              <td>{upload.transcode?.status ?? '-'}</td>
              <td>{new Date(upload.createdAt).toLocaleString()}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  )
}
