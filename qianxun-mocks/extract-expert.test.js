'use strict'

const test = require('node:test')
const assert = require('node:assert/strict')
const { readLlmConfig } = require('./lib/llm-config')

test('readLlmConfig uses DeepSeek defaults and treats blank key as unconfigured', () => {
  const config = readLlmConfig({})
  assert.equal(config.baseUrl, 'https://api.deepseek.com')
  assert.equal(config.model, 'deepseek-flash')
  assert.equal(config.apiKey, '')
  assert.equal(config.timeoutMs, 60000)
  assert.equal(config.maxTokens, 16384)
  assert.equal(config.configured, false)
})

test('readLlmConfig reads ARCHIVE_LLM overrides', () => {
  const config = readLlmConfig({
    ARCHIVE_LLM_BASE_URL: 'http://127.0.0.1:18081/',
    ARCHIVE_LLM_MODEL: 'deepseek-flash',
    ARCHIVE_LLM_API_KEY: 'test-key',
    ARCHIVE_LLM_TIMEOUT_MS: '15000'
  })
  assert.equal(config.baseUrl, 'http://127.0.0.1:18081')
  assert.equal(config.apiKey, 'test-key')
  assert.equal(config.timeoutMs, 15000)
  assert.equal(config.configured, true)
})

const { fileText, resolveSource } = require('./lib/source-text')

function storedDocx(xml) {
  const name = Buffer.from('word/document.xml')
  const data = Buffer.from(xml)
  const header = Buffer.alloc(30)
  header.writeUInt32LE(0x04034b50, 0)
  header.writeUInt16LE(0, 8)
  header.writeUInt32LE(data.length, 18)
  header.writeUInt16LE(name.length, 26)
  header.writeUInt16LE(0, 28)
  return Buffer.concat([header, name, data])
}

test('fileText strips docx xml tags', () => {
  const text = fileText('resume.docx', storedDocx('<w:t>姓名：林启年</w:t>'))
  assert.equal(text, '姓名：林启年')
})

test('resolveSource reads uploaded file text by fileId', () => {
  const files = new Map([
    ['file-1', { filename: 'resume.txt', content: '姓名：林启年\n邮箱：lin.qinian.archive@example.com' }]
  ])
  const prompt = JSON.stringify({
    task: 'extract-person-organization',
    sourceKind: 'unstructured',
    fileId: 'file-1',
    properties: [{ iri: 'https://schema.org/name' }],
    relationTypes: [{ id: 'family' }],
    communicationChannels: [{ id: 'call' }]
  })
  const resolved = resolveSource(prompt, files)
  assert.match(resolved.source, /林启年/)
  assert.equal(resolved.request.fileId, 'file-1')
})

test('resolveSource joins structured record texts', () => {
  const prompt = JSON.stringify({
    sourceKind: 'structured',
    records: [{ text: '抽取验收人 extract-core@example.com' }]
  })
  const resolved = resolveSource(prompt, new Map())
  assert.equal(resolved.source, '抽取验收人 extract-core@example.com')
})

test('resolveSource fails when fileId is missing', () => {
  const prompt = JSON.stringify({ sourceKind: 'unstructured', fileId: 'missing' })
  assert.throws(() => resolveSource(prompt, new Map()), /找不到上传文件/)
})

test('resolveSource fails when source text is empty', () => {
  const files = new Map([['file-1', { filename: 'empty.txt', content: '   ' }]])
  const prompt = JSON.stringify({ sourceKind: 'unstructured', fileId: 'file-1' })
  assert.throws(() => resolveSource(prompt, files), /抽取材料为空/)
})

const http = require('node:http')
const { extractWithLlm, normalizeExpertJson } = require('./lib/extract-expert')

function startFakeLlm(handler) {
  const server = http.createServer(async (req, res) => {
    const chunks = []
    for await (const chunk of req) {
      chunks.push(chunk)
    }
    const body = Buffer.concat(chunks).toString('utf8')
    handler(req, body, res)
  })
  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address()
      resolve({
        url: `http://127.0.0.1:${port}`,
        close: () => new Promise((done) => server.close(done))
      })
    })
  })
}

function completion(content) {
  return JSON.stringify({
    choices: [{ message: { role: 'assistant', content } }]
  })
}

test('normalizeExpertJson unwraps fenced JSON and fills missing arrays', () => {
  const raw = '```json\n{"persons":[{"properties":[{"iri":"https://schema.org/name","value":"林启年","confidence":0.96,"evidence":"姓名：林启年"}]}]}\n```'
  const parsed = JSON.parse(normalizeExpertJson(raw))
  assert.equal(parsed.persons[0].properties[0].value, '林启年')
  assert.deepEqual(parsed.organizations, [])
  assert.deepEqual(parsed.relations, [])
  assert.deepEqual(parsed.personRelations, [])
  assert.deepEqual(parsed.communications, [])
  assert.deepEqual(parsed.unaligned, [])
})

test('normalizeExpertJson rejects non-json and non-entity persons', () => {
  assert.throws(() => normalizeExpertJson('not-json'), /JSON 无法解析/)
  assert.throws(
    () => normalizeExpertJson('{"persons":[{"iri":"https://schema.org/name","value":"林启年"}],"organizations":[]}'),
    /人物或机构不是实体数组/
  )
})

test('extractWithLlm fails when api key is missing', async () => {
  await assert.rejects(
    () => extractWithLlm({
      prompt: JSON.stringify({ records: [{ text: '林启年' }] }),
      files: new Map(),
      config: { configured: false, apiKey: '', model: 'deepseek-flash', baseUrl: 'http://127.0.0.1:9', timeoutMs: 1000 }
    }),
    /未配置大模型/
  )
})

test('extractWithLlm sends ontology lists and source text to DeepSeek', async () => {
  let received = ''
  const fake = await startFakeLlm((req, body, res) => {
    received = body
    res.writeHead(200, { 'Content-Type': 'application/json' })
    res.end(completion(JSON.stringify({
      persons: [{
        properties: [
          { iri: 'https://schema.org/name', value: '林启年', confidence: 0.97, evidence: '姓名：林启年' },
          { iri: 'https://schema.org/identifier', value: '110101198403156718', confidence: 0.97, evidence: '证件号' }
        ]
      }],
      organizations: [{
        properties: [{ iri: 'https://schema.org/name', value: '北京华清精密仪器研究所', confidence: 0.95, evidence: '任职' }]
      }],
      relations: [{ personIndex: 0, organizationIndex: 0, property: 'https://schema.org/worksFor', confidence: 0.95 }],
      personRelations: [{
        fromPersonIndex: 0,
        toPersonIndex: 0,
        fromIdentity: { identifier: '110101198403156718' },
        toIdentity: { email: 'shen.ruolan.archive@example.com' },
        type: 'family',
        confidence: 0.93,
        evidence: '配偶沈若兰'
      }],
      communications: [{
        subjectPersonIndex: 0,
        peerPersonIndex: 0,
        subjectIdentity: { telephone: '13800138001' },
        peerIdentity: { telephone: '13900139002' },
        channel: 'call',
        occurredAt: '2024-03-12T09:15:00+08:00',
        direction: 'outbound',
        durationSeconds: 186,
        size: null,
        confidence: 0.92,
        evidence: '通话记录'
      }],
      unaligned: []
    })))
  })
  try {
    const files = new Map([['file-1', {
      filename: '01-林启年-完整简历.docx',
      content: '个人简历\n姓名：林启年\n证件号：110101198403156718'
    }]])
    const prompt = JSON.stringify({
      sourceKind: 'unstructured',
      fileId: 'file-1',
      properties: [{ iri: 'https://schema.org/name', label: '显示名' }],
      relationTypes: [{ id: 'family' }],
      communicationChannels: [{ id: 'call' }]
    })
    const raw = await extractWithLlm({
      prompt,
      files,
      config: {
        configured: true,
        apiKey: 'test-key',
        model: 'deepseek-flash',
        baseUrl: fake.url,
        timeoutMs: 5000
      }
    })
    const parsed = JSON.parse(raw)
    assert.equal(parsed.persons[0].properties[0].value, '林启年')
    assert.equal(parsed.personRelations[0].type, 'family')
    assert.equal(parsed.communications[0].channel, 'call')
    assert.match(received, /deepseek-flash/)
    const sent = JSON.parse(received)
    assert.deepEqual(sent.thinking, { type: 'disabled' })
    assert.match(received, /林启年/)
    assert.match(received, /https:\/\/schema.org\/name/)
    assert.match(received, /family/)
    assert.match(received, /call/)
    assert.match(received, /worksFor/)
    assert.match(received, /对象属性/)
    assert.match(received, /sourceDocument/)
    assert.match(received, /taxID/)
    assert.match(received, /同名不同人/)
    assert.match(received, /结构化记录/)
    assert.match(received, /recordFields/)
    assert.match(received, /workExperience/)
    assert.match(received, /educationExperience/)
    assert.match(received, /"max_tokens":16384/)
    assert.match(received, /紧凑 JSON/)
    assert.doesNotMatch(JSON.stringify(parsed.persons), /个人简历/)
  } finally {
    await fake.close()
  }
})

test('extractWithLlm fails when model returns non-json', async () => {
  const fake = await startFakeLlm((_req, _body, res) => {
    res.writeHead(200, { 'Content-Type': 'application/json' })
    res.end(completion('not-json'))
  })
  try {
    await assert.rejects(
      () => extractWithLlm({
        prompt: JSON.stringify({ records: [{ text: '林启年 lin@example.com' }] }),
        files: new Map(),
        config: {
          configured: true,
          apiKey: 'test-key',
          model: 'deepseek-flash',
          baseUrl: fake.url,
          timeoutMs: 5000
        }
      }),
      /JSON 无法解析/
    )
  } finally {
    await fake.close()
  }
})

const { extractFromFakePrompt, startFakeDeepSeek } = require('./fake-deepseek')

test('fake DeepSeek returns email from CoreFlowIT source text', () => {
  const prompt = JSON.stringify({
    source: '抽取验收人 extract-core@example.com',
    properties: [{ iri: 'https://schema.org/email' }]
  })
  const parsed = JSON.parse(extractFromFakePrompt(prompt))
  assert.equal(parsed.persons[0].properties.some((item) => item.value === 'extract-core@example.com'), true)
  assert.equal(Array.isArray(parsed.personRelations), true)
  assert.equal(Array.isArray(parsed.communications), true)
})

test('fake DeepSeek HTTP path reads source from system and user messages', async () => {
  const server = startFakeDeepSeek(0)
  await new Promise((resolve, reject) => {
    if (server.listening) {
      resolve()
      return
    }
    server.once('listening', resolve)
    server.once('error', reject)
  })
  try {
    const { port } = server.address()
    const response = await fetch(`http://127.0.0.1:${port}/chat/completions`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        messages: [
          {
            role: 'system',
            content: '你是档案本体抽取模型。根据材料正文和已发布本体清单抽取人物、机构、关系与通联，只输出符合约定结构的 JSON。'
          },
          {
            role: 'user',
            content: JSON.stringify({
              task: 'extract-person-organization',
              source: '抽取验收人 extract-core@example.com',
              properties: [{ iri: 'https://schema.org/email' }]
            })
          }
        ]
      })
    })
    const body = await response.json()
    const parsed = JSON.parse(body.choices[0].message.content)
    const properties = parsed.persons[0].properties
    const email = properties.find((item) => item.iri === 'https://schema.org/email')
    const name = properties.find((item) => item.iri === 'https://schema.org/name')
    assert.equal(email.value, 'extract-core@example.com')
    assert.equal(name.value, '抽取验收人')
  } finally {
    await new Promise((done) => server.close(done))
  }
})

const fs = require('node:fs')
const path = require('node:path')

test('runtime server no longer contains regex extract helpers', () => {
  const source = fs.readFileSync(path.join(__dirname, 'server.js'), 'utf8')
  assert.equal(source.includes('personNameFrom'), false)
  assert.equal(source.includes('extractFromPrompt'), false)
  assert.equal(source.includes('extractWithLlm'), true)
})

test('extractWithLlm fails when model times out', async () => {
  const fake = await startFakeLlm((_req, _body, res) => {
    setTimeout(() => {
      res.writeHead(200, { 'Content-Type': 'application/json' })
      res.end(completion('{"persons":[],"organizations":[]}'))
    }, 400)
  })
  try {
    await assert.rejects(
      () => extractWithLlm({
        prompt: JSON.stringify({ records: [{ text: '林启年 lin@example.com' }] }),
        files: new Map(),
        config: {
          configured: true,
          apiKey: 'test-key',
          model: 'deepseek-flash',
          baseUrl: fake.url,
          timeoutMs: 50
        }
      }),
      /大模型抽取超时/
    )
  } finally {
    await fake.close()
  }
})

test('extractWithLlm fails when model returns empty content', async () => {
  const fake = await startFakeLlm((_req, _body, res) => {
    res.writeHead(200, { 'Content-Type': 'application/json' })
    res.end(completion(''))
  })
  try {
    await assert.rejects(
      () => extractWithLlm({
        prompt: JSON.stringify({ records: [{ text: '林启年 lin@example.com' }] }),
        files: new Map(),
        config: {
          configured: true,
          apiKey: 'test-key',
          model: 'deepseek-flash',
          baseUrl: fake.url,
          timeoutMs: 5000
        }
      }),
      /大模型返回空内容/
    )
  } finally {
    await fake.close()
  }
})

test('extractWithLlm fails when fake LLM returns HTTP error', async () => {
  const fake = await startFakeLlm((_req, _body, res) => {
    res.writeHead(503, { 'Content-Type': 'application/json' })
    res.end(JSON.stringify({ error: 'upstream unavailable' }))
  })
  try {
    await assert.rejects(
      () => extractWithLlm({
        prompt: JSON.stringify({ records: [{ text: '林启年 lin@example.com' }] }),
        files: new Map(),
        config: {
          configured: true,
          apiKey: 'test-key',
          model: 'deepseek-flash',
          baseUrl: fake.url,
          timeoutMs: 5000
        }
      }),
      /大模型抽取失败: HTTP 503/
    )
  } finally {
    await fake.close()
  }
})

test('extract-expert HTTP path without api key returns 未配置大模型', async () => {
  const previousKey = process.env.ARCHIVE_LLM_API_KEY
  delete process.env.ARCHIVE_LLM_API_KEY
  const { createApp } = require('./server')
  const app = createApp()
  const server = await new Promise((resolve) => {
    const listening = app.listen(0, '127.0.0.1', () => resolve(listening))
  })
  try {
    const { port } = server.address()
    const response = await fetch(`http://127.0.0.1:${port}/QianXunService/v1/chat/completions`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', userId: '2' },
      body: JSON.stringify({
        model: 'extract-expert',
        stream: false,
        messages: [{ role: 'user', content: JSON.stringify({ records: [{ text: '林启年' }] }) }]
      })
    })
    const body = await response.json()
    assert.equal(response.ok, false)
    assert.match(String(body.error || ''), /未配置大模型/)
  } finally {
    await new Promise((done) => server.close(done))
    if (previousKey == null) {
      delete process.env.ARCHIVE_LLM_API_KEY
    } else {
      process.env.ARCHIVE_LLM_API_KEY = previousKey
    }
  }
})
