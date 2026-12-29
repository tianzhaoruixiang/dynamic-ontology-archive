export type ParsedRequest = {
  jsonArg: Record<string, any>
  generalArgument: {
    userId: number | string
    loginName: string
    userIp: string
  }
}

export function parseRequest(init?: RequestInit): ParsedRequest {
  return JSON.parse(String(init?.body ?? '{}')) as ParsedRequest
}

export function requestJsonArg(init?: RequestInit): Record<string, any> {
  return parseRequest(init).jsonArg ?? {}
}

export function base64Of(text: string): string {
  const bytes = new TextEncoder().encode(text)
  let binary = ''
  for (const byte of bytes) {
    binary += String.fromCharCode(byte)
  }
  return btoa(binary)
}

export function binaryEnvelope(fileName: string, contentType: string, text: string): Response {
  return new Response(JSON.stringify({
    code: 0,
    data: { fileName, contentType, contentBase64: base64Of(text) },
    message: 'success'
  }), { status: 200 })
}

/** 等 FileReader 读完文件（真实定时器下是一个宏任务）。 */
export async function settleFileRead(): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, 20))
}

export function readBlobText(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result ?? ''))
    reader.onerror = () => reject(reader.error || new Error('读取失败'))
    reader.readAsText(blob)
  })
}
