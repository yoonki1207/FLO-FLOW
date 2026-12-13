import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import AppLayout from './components/AppLayout.tsx'
import './index.css'
import IngestBatchDetailPage from './pages/IngestBatchDetailPage.tsx'
import IngestBatchListPage from './pages/IngestBatchListPage.tsx'
import ReleaseDetailPage from './pages/ReleaseDetailPage.tsx'
import UploadDetailPage from './pages/UploadDetailPage.tsx'
import UploadListPage from './pages/UploadListPage.tsx'
import UploadPage from './pages/UploadPage.tsx'

const queryClient = new QueryClient()

const router = createBrowserRouter([
  {
    // A route without a path: it draws AppLayout around whichever child matches the URL.
    element: <AppLayout />,
    children: [
      { path: '/', element: <UploadListPage /> },
      { path: '/upload', element: <UploadPage /> },
      { path: '/uploads/:id', element: <UploadDetailPage /> },
      { path: '/ingest-batches', element: <IngestBatchListPage /> },
      { path: '/ingest-batches/:id', element: <IngestBatchDetailPage /> },
      { path: '/releases/:id', element: <ReleaseDetailPage /> },
    ],
  },
])

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
)
