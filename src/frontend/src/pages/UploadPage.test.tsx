import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { expect, test, vi } from 'vitest'
import { uploadFile, type Upload } from '../api/uploads.ts'
import UploadPage from './UploadPage.tsx'

// Replaces every function in the module with a mock, so no request leaves the test.
vi.mock('../api/uploads.ts')

/** Shows the upload screen and returns its hidden file input. */
function renderPage(): HTMLInputElement {
  const { container } = render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/upload']}>
        <Routes>
          <Route path="/upload" element={<UploadPage />} />
          <Route path="/uploads/:id" element={<p>upload page</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return container.querySelector('input[type="file"]')!
}

function choose(input: HTMLInputElement, name: string) {
  fireEvent.change(input, { target: { files: [new File(['RIFF'], name)] } })
}

function sendButton(): HTMLButtonElement {
  return screen.getByRole('button', { name: '올리기' })
}

test('stops a file that is not WAV or FLAC before sending it', () => {
  choose(renderPage(), 'mixdown.mp3')

  expect(screen.getByText('WAV나 FLAC 파일만 올릴 수 있습니다.')).toBeTruthy()
  expect(sendButton().disabled).toBe(true)
})

test('sends the chosen file and opens its page', async () => {
  vi.mocked(uploadFile).mockResolvedValue({ id: '625f97c7' } as Upload)
  choose(renderPage(), 'pretty lies.wav')

  fireEvent.click(sendButton())

  expect(await screen.findByText('upload page')).toBeTruthy()
  expect(uploadFile).toHaveBeenCalledOnce()
})

test('shows why the api refused the file', async () => {
  vi.mocked(uploadFile).mockRejectedValue(new Error('The file content is not a valid WAV file.'))
  choose(renderPage(), 'renamed.wav')

  fireEvent.click(sendButton())

  expect(await screen.findByText('The file content is not a valid WAV file.')).toBeTruthy()
})
