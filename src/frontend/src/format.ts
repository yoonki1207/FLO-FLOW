/** Shows a byte count in megabytes, for example "52.3 MB". */
export function formatBytes(bytes: number): string {
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}
