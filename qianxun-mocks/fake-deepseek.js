'use strict'

const http = require('http')

function readSource(prompt) {
  try {
    const parsed = JSON.parse(prompt)
    if (parsed && typeof parsed.source === 'string') {
      return parsed.source
    }
  } catch (_ex) {
    return String(prompt || '')
  }
  return String(prompt || '')
}

function promptFromMessages(messages) {
  const list = Array.isArray(messages) ? messages : []
  for (const item of list) {
    const content = String(item && item.content ? item.content : '')
    try {
      const parsed = JSON.parse(content)
      if (parsed && typeof parsed.source === 'string') {
        return content
      }
    } catch (_ex) {
      // system prompts are not JSON; keep looking for the user payload
    }
  }
  return list.map((item) => String(item && item.content ? item.content : '')).join('\n')
}

function extractFromFakePrompt(prompt) {
  const source = readSource(prompt)
  const emailMatch = source.match(/[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}/i)
  const nameMatch = source.match(/[\u4e00-\u9fa5]{2,8}/)
  const properties = []
  if (nameMatch) {
    properties.push({
      iri: 'https://schema.org/name',
      value: nameMatch[0],
      confidence: 0.96,
      evidence: nameMatch[0]
    })
  }
  if (emailMatch) {
    properties.push({
      iri: 'https://schema.org/email',
      value: emailMatch[0],
      confidence: 0.96,
      evidence: emailMatch[0]
    })
  }
  return JSON.stringify({
    persons: properties.length ? [{ properties }] : [],
    organizations: [],
    relations: [],
    personRelations: [],
    communications: [],
    unaligned: []
  })
}

function startFakeDeepSeek(port) {
  const server = http.createServer((req, res) => {
    if (req.method !== 'POST' || req.url !== '/chat/completions') {
      res.writeHead(404)
      res.end()
      return
    }
    const chunks = []
    req.on('data', (chunk) => chunks.push(chunk))
    req.on('end', () => {
      const body = JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}')
      const messages = Array.isArray(body.messages) ? body.messages : []
      const prompt = promptFromMessages(messages)
      const content = extractFromFakePrompt(prompt)
      res.writeHead(200, { 'Content-Type': 'application/json' })
      res.end(JSON.stringify({
        choices: [{ message: { role: 'assistant', content } }]
      }))
    })
  })
  server.listen(port, '127.0.0.1')
  return server
}

if (require.main === module) {
  const port = Number(process.env.FAKE_DEEPSEEK_PORT || 18081)
  startFakeDeepSeek(port)
  console.log(`[fake-deepseek] listening on http://127.0.0.1:${port}`)
}

module.exports = { extractFromFakePrompt, startFakeDeepSeek }
