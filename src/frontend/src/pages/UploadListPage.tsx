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
      <table className="w-full text-left text-sm max-md:block">
        <thead className="border-b max-md:sr-only">
          <tr>
            <th className="py-2">파일 이름</th>
            <th>크기</th>
            <th>검사</th>
            <th>변환</th>
            <th>올린 시각</th>
          </tr>
        </thead>
        <tbody className="max-md:block">
          {uploads.map((upload) => (
            <tr key={upload.id} className="border-b border-slate-200 max-md:grid max-md:grid-cols-2 max-md:gap-y-2 max-md:py-3 max-md:text-xs">
              <td className="col-span-2 text-sm md:w-1/3 md:py-2 md:pr-3">
                <Link to={`/uploads/${upload.id}`} className="inline-flex items-center gap-1.5 wrap-anywhere text-indigo-600 hover:underline">
                  {upload.transcode?.status === 'SUCCEEDED' && (
                    <svg role="img" aria-label="재생 화면 열기" className="size-5 shrink-0" viewBox="0 0 20 20">
                      <circle cx="10" cy="10" r="10" fill="currentColor" />
                      <path d="M8 5.8v8.4l6-4.2z" fill="white" />
                    </svg>
                  )}
                  {upload.filename}
                </Link>
              </td>
              <td className="col-span-2 max-md:text-slate-500">{upload.size.toLocaleString()} bytes</td>
              <td><span className="text-slate-500 md:hidden">검사 </span>{upload.status}</td>
              <td><span className="text-slate-500 md:hidden">변환 </span>{upload.transcode?.status ?? '-'}</td>
              <td className="col-span-2 max-md:text-slate-500">{new Date(upload.createdAt).toLocaleString()}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  )
}
