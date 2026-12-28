# DeepSeek 智能化抽取专家 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把本地 `qianxun-mocks` 的 `extract-expert` 从正则抽取改为调用 DeepSeek，按已发布本体合同返回人物、机构、关系与通联。

**Architecture:** `extract-expert` 继续对外提供千寻协议。收到抽取请求后，mock 读取 `fileId` 正文或结构化 `records`，把正文和本体清单送给 DeepSeek，再校验并返回专家 JSON。后端对齐、融合、审核、入库流程保持不变。自动化测试使用本地假 DeepSeek，不访问外网。

**Tech Stack:** Node.js 18+、Express、`node:test`、DeepSeek OpenAI 兼容接口、Spring Boot 配置、Docker Compose

## Global Constraints

- 模型：DeepSeek，OpenAI 兼容接口
- 实现路径：改造 `qianxun-mocks` 的 `extract-expert`，由它调用 DeepSeek
- 无密钥：直接失败，提示未配置大模型
- 正则回退：运行时取消
- 后端职责：不改对齐、融合、审核、入库主流程
- 其他专家：`tag-expert`、`ontology-expert`、`review-expert` 仍走现有 mock
- 密钥：只通过环境变量提供，不写入仓库
- `ARCHIVE_LLM_BASE_URL` 默认 `https://api.deepseek.com`
- `ARCHIVE_LLM_MODEL` 默认 `deepseek-chat`
- `ARCHIVE_LLM_API_KEY` 默认为空
- `ARCHIVE_LLM_TIMEOUT_MS` 默认 `60000`
- `archive.qianxun.timeout-ms` 新默认值 `60000`
- 姓名不得取「个人简历」「补充材料」「基本信息」等标题
- 提交仅在用户明确要求时执行

## File Structure

- Create: `qianxun-mocks/lib/llm-config.js` — 读取 DeepSeek 环境变量
- Create: `qianxun-mocks/lib/source-text.js` — DOCX / 文本正文与请求源文本
- Create: `qianxun-mocks/lib/extract-expert.js` — 提示词、调用 DeepSeek、校验专家 JSON
- Create: `qianxun-mocks/extract-expert.test.js` — mock 单测，使用本地假 DeepSeek
- Create: `qianxun-mocks/fake-deepseek.js` — 给 `CoreFlowIT` 用的可启动假 DeepSeek
- Modify: `qianxun-mocks/server.js` — `extract-expert` 改为调用 `extractWithLlm`，删除运行时正则抽取
- Modify: `qianxun-mocks/package.json` — 增加 `test` 与 `fake-llm` 脚本
- Modify: `qianxun-mocks/Dockerfile` — 复制 `lib/` 与 `fake-deepseek.js`
- Modify: `backend/src/main/java/com/archive/qianxun/QianxunProperties.java` — 默认超时改为 60000
- Modify: `backend/src/main/resources/application.yml` — 千寻超时改为 60000
- Modify: `backend/src/test/resources/application.yml` — 测试超时改为 60000
- Modify: `docker-compose.yaml` — 把 `ARCHIVE_LLM_*` 传给 `qianxun-mocks`
- Modify: `.env.example` — 补充 mock 侧密钥说明，密钥保持为空
- Modify: `README.md` — 启动假 DeepSeek、配置密钥、超时说明

---

### Task 1: 读取配置并在无密钥时失败

**Files:**
- Create: `qianxun-mocks/lib/llm-config.js`
- Create: `qianxun-mocks/extract-expert.test.js`
- Modify: `qianxun-mocks/package.json`

**Interfaces:**
- Produces: `readLlmConfig(env)` 返回 `{ baseUrl, apiKey, model, timeoutMs, configured }`
- Produces: `configured === true` 仅当 `apiKey` 与 `model` 都非空

- [ ] **Step 1: Write the failing test**

把 `qianxun-mocks/package.json` 的 `scripts` 改成：

```json
{
  "start": "node server.js",
  "test": "node --test extract-expert.test.js",
  "fake-llm": "node fake-deepseek.js"
}
```

创建 `qianxun-mocks/extract-expert.test.js`：

```javascript
'use strict'

const test = require('node:test')
const assert = require('node:assert/strict')
const { readLlmConfig } = require('./lib/llm-config')

test('readLlmConfig uses DeepSeek defaults and treats blank key as unconfigured', () => {
  const config = readLlmConfig({})
  assert.equal(config.baseUrl, 'https://api.deepseek.com')
  assert.equal(config.model, 'deepseek-chat')
  assert.equal(config.apiKey, '')
  assert.equal(config.timeoutMs, 60000)
  assert.equal(config.configured, false)
})

test('readLlmConfig reads ARCHIVE_LLM overrides', () => {
  const config = readLlmConfig({
    ARCHIVE_LLM_BASE_URL: 'http://127.0.0.1:18081/',
    ARCHIVE_LLM_MODEL: 'deepseek-chat',
    ARCHIVE_LLM_API_KEY: 'test-key',
    ARCHIVE_LLM_TIMEOUT_MS: '15000'
  })
  assert.equal(config.baseUrl, 'http://127.0.0.1:18081')
  assert.equal(config.apiKey, 'test-key')
  assert.equal(config.timeoutMs, 15000)
  assert.equal(config.configured, true)
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd qianxun-mocks && npm test`

Expected: FAIL，报错包含 `Cannot find module './lib/llm-config'`

- [ ] **Step 3: Write minimal implementation**

创建 `qianxun-mocks/lib/llm-config.js`：

```javascript
'use strict'

function trimSlash(value) {
  const text = String(value || '').trim()
  if (!text) {
    return 'https://api.deepseek.com'
  }
  return text.endsWith('/') ? text.slice(0, -1) : text
}

function readLlmConfig(env) {
  const source = env || {}
  const apiKey = String(source.ARCHIVE_LLM_API_KEY || '').trim()
  const model = String(source.ARCHIVE_LLM_MODEL || 'deepseek-chat').trim()
  const timeoutMs = Number(source.ARCHIVE_LLM_TIMEOUT_MS || 60000)
  return {
    baseUrl: trimSlash(source.ARCHIVE_LLM_BASE_URL),
    apiKey,
    model: model || 'deepseek-chat',
    timeoutMs: Number.isFinite(timeoutMs) && timeoutMs > 0 ? timeoutMs : 60000,
    configured: Boolean(apiKey && (model || 'deepseek-chat'))
  }
}

module.exports = { readLlmConfig }
```

- [ ] **Step 4: Run test to verify it passes**

Run: `cd qianxun-mocks && npm test`

Expected: PASS，2 tests

- [ ] **Step 5: Commit**

仅当用户明确要求提交时执行：

```bash
git add qianxun-mocks/lib/llm-config.js qianxun-mocks/extract-expert.test.js qianxun-mocks/package.json
git commit -m "test: read DeepSeek config for local extract expert"
```

---

### Task 2: 从请求和文件中取出待抽取正文

**Files:**
- Create: `qianxun-mocks/lib/source-text.js`
- Modify: `qianxun-mocks/extract-expert.test.js`
- Modify: `qianxun-mocks/server.js`

**Interfaces:**
- Consumes: 上传缓存 `files: Map<string, { filename, buffer, content }>`
- Produces: `fileText(filename, buffer)` 返回去标签后的正文
- Produces: `resolveSource(prompt, files)` 返回 `{ request, source }`；找不到文件或正文为空时抛出带 `statusCode` 的 Error

- [ ] **Step 1: Write the failing test**

在 `qianxun-mocks/extract-expert.test.js` 末尾追加：

```javascript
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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd qianxun-mocks && npm test`

Expected: FAIL，报错包含 `Cannot find module './lib/source-text'`

- [ ] **Step 3: Write minimal implementation**

创建 `qianxun-mocks/lib/source-text.js`：

```javascript
'use strict'

const zlib = require('zlib')

function fail(message) {
  const error = new Error(message)
  error.statusCode = 500
  return error
}

function readZipEntry(buffer, entryName) {
  let offset = 0
  while (offset + 30 <= buffer.length) {
    if (buffer.readUInt32LE(offset) !== 0x04034b50) {
      break
    }
    const flags = buffer.readUInt16LE(offset + 6)
    const method = buffer.readUInt16LE(offset + 8)
    const compSize = buffer.readUInt32LE(offset + 18)
    const nameLen = buffer.readUInt16LE(offset + 26)
    const extraLen = buffer.readUInt16LE(offset + 28)
    const name = buffer.slice(offset + 30, offset + 30 + nameLen).toString('utf8')
    const dataStart = offset + 30 + nameLen + extraLen
    if ((flags & 0x8) !== 0 && compSize === 0) {
      return null
    }
    const data = buffer.slice(dataStart, dataStart + compSize)
    if (name === entryName) {
      if (method === 0) {
        return data
      }
      if (method === 8) {
        return zlib.inflateRawSync(data)
      }
      return null
    }
    offset = dataStart + compSize
  }
  return null
}

function fileText(filename, buffer) {
  if (/\.docx$/i.test(filename || '')) {
    const xml = readZipEntry(buffer, 'word/document.xml')
    if (xml) {
      return xml.toString('utf8')
        .replace(/<[^>]+>/g, ' ')
        .replace(/&amp;/g, '&')
        .replace(/&lt;/g, '<')
        .replace(/&gt;/g, '>')
        .replace(/\s+/g, ' ')
        .trim()
    }
  }
  return buffer.toString('utf8')
}

function parseRequest(prompt) {
  try {
    const parsed = JSON.parse(prompt)
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return parsed
    }
  } catch (_ex) {
    return { raw: prompt }
  }
  return { raw: prompt }
}

function recordTexts(records) {
  if (!Array.isArray(records)) {
    return []
  }
  return records.map((item) => {
    if (item == null) {
      return ''
    }
    if (typeof item === 'string') {
      return item
    }
    if (typeof item.text === 'string') {
      return item.text
    }
    return JSON.stringify(item)
  }).filter((item) => item.trim())
}

function resolveSource(prompt, files) {
  const request = parseRequest(prompt)
  if (request.fileId) {
    const stored = files.get(request.fileId)
    if (!stored) {
      throw fail('找不到上传文件')
    }
    const source = String(stored.content || '').trim()
    if (!source) {
      throw fail('抽取材料为空')
    }
    return { request, source }
  }
  const texts = recordTexts(request.records)
  const source = texts.join('\n').trim()
  if (!source) {
    throw fail('抽取材料为空')
  }
  return { request, source }
}

module.exports = { fileText, resolveSource, readZipEntry }
```

把 `qianxun-mocks/server.js` 顶部改为：

```javascript
'use strict'

const express = require('express')
const cors = require('cors')
const multer = require('multer')
const { fileText } = require('./lib/source-text')
```

删除 `server.js` 中的 `readZipEntry` 与 `fileText` 函数，保留上传时对 `fileText` 的调用。此时正则抽取函数先留着，Task 3 再删。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd qianxun-mocks && npm test`

Expected: PASS，7 tests

- [ ] **Step 5: Commit**

仅当用户明确要求提交时执行：

```bash
git add qianxun-mocks/lib/source-text.js qianxun-mocks/extract-expert.test.js qianxun-mocks/server.js
git commit -m "feat: resolve extract source text from files and records"
```

---

### Task 3: 调用 DeepSeek 并按专家合同返回 JSON

**Files:**
- Create: `qianxun-mocks/lib/extract-expert.js`
- Modify: `qianxun-mocks/extract-expert.test.js`
- Modify: `qianxun-mocks/server.js`

**Interfaces:**
- Consumes: `readLlmConfig`、`resolveSource`
- Produces: `normalizeExpertJson(raw)` 返回专家 JSON 字符串
- Produces: `extractWithLlm({ prompt, files, config, fetchImpl })` 返回专家 JSON 字符串
- 无密钥时抛出 `未配置大模型`
- 非 JSON，或 `persons` / `organizations` 不是实体数组时抛出对应错误
- 缺少数组字段时补成空数组

- [ ] **Step 1: Write the failing test**

在 `qianxun-mocks/extract-expert.test.js` 末尾追加：

```javascript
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
      config: { configured: false, apiKey: '', model: 'deepseek-chat', baseUrl: 'http://127.0.0.1:9', timeoutMs: 1000 }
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
        model: 'deepseek-chat',
        baseUrl: fake.url,
        timeoutMs: 5000
      }
    })
    const parsed = JSON.parse(raw)
    assert.equal(parsed.persons[0].properties[0].value, '林启年')
    assert.equal(parsed.personRelations[0].type, 'family')
    assert.equal(parsed.communications[0].channel, 'call')
    assert.match(received, /deepseek-chat/)
    assert.match(received, /林启年/)
    assert.match(received, /https:\/\/schema.org\/name/)
    assert.match(received, /family/)
    assert.match(received, /call/)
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
          model: 'deepseek-chat',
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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd qianxun-mocks && npm test`

Expected: FAIL，报错包含 `Cannot find module './lib/extract-expert'`

- [ ] **Step 3: Write minimal implementation**

创建 `qianxun-mocks/lib/extract-expert.js`：

```javascript
'use strict'

const { resolveSource } = require('./source-text')

function fail(message) {
  const error = new Error(message)
  error.statusCode = 500
  return error
}

function unwrapJson(raw) {
  let text = String(raw || '').trim()
  if (text.startsWith('```')) {
    const firstNl = text.indexOf('\n')
    const lastFence = text.lastIndexOf('```')
    if (firstNl > 0 && lastFence > firstNl) {
      text = text.slice(firstNl + 1, lastFence).trim()
    }
  }
  return text
}

function asArray(value) {
  return Array.isArray(value) ? value : []
}

function isEntityArray(value) {
  if (!Array.isArray(value)) {
    return false
  }
  return value.every((item) => item && typeof item === 'object' && Array.isArray(item.properties))
}

function normalizeExpertJson(raw) {
  let parsed
  try {
    parsed = JSON.parse(unwrapJson(raw))
  } catch (_ex) {
    throw fail('大模型返回的 JSON 无法解析')
  }
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw fail('大模型返回的 JSON 无法解析')
  }
  const persons = parsed.persons == null ? [] : parsed.persons
  const organizations = parsed.organizations == null ? [] : parsed.organizations
  if (!isEntityArray(persons) || !isEntityArray(organizations)) {
    throw fail('人物或机构不是实体数组')
  }
  const normalized = {
    persons,
    organizations,
    relations: asArray(parsed.relations),
    personRelations: asArray(parsed.personRelations),
    communications: asArray(parsed.communications),
    unaligned: asArray(parsed.unaligned)
  }
  if (Array.isArray(parsed.proposedProperties)) {
    normalized.proposedProperties = parsed.proposedProperties
  }
  return JSON.stringify(normalized)
}

function buildUserPrompt(request, source) {
  return JSON.stringify({
    task: 'extract-person-organization',
    sourceKind: request.sourceKind || (request.fileId ? 'unstructured' : 'structured'),
    properties: Array.isArray(request.properties) ? request.properties : [],
    relationTypes: Array.isArray(request.relationTypes) ? request.relationTypes : [],
    communicationChannels: Array.isArray(request.communicationChannels) ? request.communicationChannels : [],
    source,
    output: [
      '只返回 JSON 对象，字段必须是 persons、organizations、relations、personRelations、communications、unaligned。proposedProperties 可选。',
      'persons 和 organizations 的每个元素必须是实体对象，属性放在 properties 数组里。',
      'properties 每项包含 iri、value、confidence、evidence。已知属性的 iri 来自给定属性列表。',
      'relations 每项包含 personIndex、organizationIndex、property、confidence，下标从 0 开始。',
      'personRelations 每项包含 fromPersonIndex、toPersonIndex、fromIdentity、toIdentity、type、confidence、evidence。type 必须来自 relationTypes。',
      'communications 每项包含 subjectPersonIndex、peerPersonIndex、subjectIdentity、peerIdentity、channel、occurredAt、direction、durationSeconds、size、confidence、evidence。channel 必须来自 communicationChannels。',
      '姓名取材料中的真实人名，不得把个人简历、补充材料、基本信息等标题当作姓名。',
      '机构名取真实机构名称。只抽取原文出现的事实，不编造。已经对齐的字段不要再放进 unaligned。'
    ].join('')
  })
}

async function extractWithLlm({ prompt, files, config, fetchImpl }) {
  if (!config || !config.configured) {
    throw fail('未配置大模型')
  }
  const { request, source } = resolveSource(prompt, files)
  const fetchFn = fetchImpl || fetch
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), config.timeoutMs)
  try {
    const response = await fetchFn(`${config.baseUrl}/chat/completions`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${config.apiKey}`,
        'Content-Type': 'application/json'
      },
      body: JSON.stringify({
        model: config.model,
        stream: false,
        response_format: { type: 'json_object' },
        messages: [
          {
            role: 'system',
            content: '你是档案本体抽取模型。根据材料正文和已发布本体清单抽取人物、机构、关系与通联，只输出符合约定结构的 JSON。'
          },
          { role: 'user', content: buildUserPrompt(request, source) }
        ]
      }),
      signal: controller.signal
    })
    if (!response.ok) {
      throw fail(`大模型抽取失败: HTTP ${response.status}`)
    }
    const body = await response.json()
    const content = body && body.choices && body.choices[0] && body.choices[0].message
      ? body.choices[0].message.content
      : ''
    if (!String(content || '').trim()) {
      throw fail('大模型返回空内容')
    }
    return normalizeExpertJson(content)
  } catch (error) {
    if (error && error.statusCode) {
      throw error
    }
    if (error && error.name === 'AbortError') {
      throw fail('大模型抽取超时')
    }
    throw fail(`大模型抽取失败: ${error.message}`)
  } finally {
    clearTimeout(timer)
  }
}

module.exports = { extractWithLlm, normalizeExpertJson, buildUserPrompt }
```

修改 `qianxun-mocks/server.js`：

1. 增加：

```javascript
const { readLlmConfig } = require('./lib/llm-config')
const { extractWithLlm } = require('./lib/extract-expert')
```

2. 把 `app.post('/QianXunService/v1/chat/completions'...)` 改成 `async`，并将

```javascript
  if (model !== 'extract-expert') {
    return res.json(completion(model, JSON.stringify({ suggestion: 'noop' })))
  }
  res.json(completion(model, JSON.stringify(extractFromPrompt(prompt))))
```

替换为：

```javascript
  if (model !== 'extract-expert') {
    return res.json(completion(model, JSON.stringify({ suggestion: 'noop' })))
  }
  try {
    const extracted = await extractWithLlm({
      prompt,
      files,
      config: readLlmConfig(process.env)
    })
    return res.json(completion(model, extracted))
  } catch (error) {
    return res.status(error.statusCode || 500).json({ error: error.message || '抽取失败' })
  }
```

3. 删除 `extractSource`、`personNameFrom`、`extractFromPrompt`、`prop`。保留 `tagFromPrompt`、`ontologyFromPrompt`、`reviewFromPrompt`。`FAIL_EXPERT` 与 `NON_JSON` 分支保留，便于现有故障注入。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd qianxun-mocks && npm test`

Expected: PASS，12 tests

- [ ] **Step 5: Commit**

仅当用户明确要求提交时执行：

```bash
git add qianxun-mocks/lib/extract-expert.js qianxun-mocks/extract-expert.test.js qianxun-mocks/server.js
git commit -m "feat: call DeepSeek from local extract expert"
```

---

### Task 4: 提高千寻超时并接入 Compose 配置

**Files:**
- Modify: `backend/src/main/java/com/archive/qianxun/QianxunProperties.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/src/test/resources/application.yml`
- Modify: `docker-compose.yaml`
- Modify: `qianxun-mocks/Dockerfile`
- Modify: `.env.example`
- Modify: `README.md`

**Interfaces:**
- Consumes: Task 3 的 `extract-expert` 运行时读取 `ARCHIVE_LLM_*`
- Produces: 后端调用千寻默认超时 `60000`；Compose 中的 `qianxun-mocks` 能读到同一组 LLM 环境变量

- [ ] **Step 1: Write the failing check**

这一步用配置核对代替新单测，因为超时和 Compose 传参没有现成断言。先确认当前值仍是旧值：

Run:

```bash
rg "timeout-ms: 30000" backend/src/main/resources/application.yml backend/src/test/resources/application.yml
rg "private int timeoutMs = 30000" backend/src/main/java/com/archive/qianxun/QianxunProperties.java
```

Expected: 三处都能搜到 `30000`

- [ ] **Step 2: Update backend timeout defaults**

`backend/src/main/java/com/archive/qianxun/QianxunProperties.java`：

```java
private int timeoutMs = 60000;
```

`backend/src/main/resources/application.yml` 的 `archive.qianxun`：

```yaml
    timeout-ms: ${ARCHIVE_QIANXUN_TIMEOUT_MS:60000}
```

`backend/src/test/resources/application.yml` 的 `archive.qianxun`：

```yaml
    timeout-ms: 60000
```

- [ ] **Step 3: Pass LLM settings into qianxun-mocks**

`docker-compose.yaml` 的 `qianxun-mocks` 改为：

```yaml
  qianxun-mocks:
    build: ./qianxun-mocks
    environment:
      ARCHIVE_LLM_BASE_URL: ${ARCHIVE_LLM_BASE_URL:-https://api.deepseek.com}
      ARCHIVE_LLM_API_KEY: ${ARCHIVE_LLM_API_KEY:-}
      ARCHIVE_LLM_MODEL: ${ARCHIVE_LLM_MODEL:-deepseek-chat}
      ARCHIVE_LLM_TIMEOUT_MS: ${ARCHIVE_LLM_TIMEOUT_MS:-60000}
    ports:
      - "${QIANXUN_PORT:-18080}:18080"
```

保留原 healthcheck。

`qianxun-mocks/Dockerfile` 改为：

```dockerfile
FROM node:22-alpine
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --omit=dev --registry=https://registry.npmmirror.com
COPY server.js ./
COPY lib ./lib
ENV PORT=18080
EXPOSE 18080
CMD ["npm", "start"]
```

`.env.example` 在现有 LLM 段落后保持：

```bash
ARCHIVE_LLM_BASE_URL=https://api.deepseek.com
ARCHIVE_LLM_MODEL=deepseek-chat
ARCHIVE_LLM_API_KEY=
ARCHIVE_LLM_TIMEOUT_MS=60000
ARCHIVE_QIANXUN_TIMEOUT_MS=60000
```

`README.md` 配置表改为：

| `archive.qianxun.timeout-ms` | `60000` | 千寻调用超时，需覆盖 DeepSeek 抽取耗时 |
| `archive.llm.api-key` | 空 | 通过环境变量 `ARCHIVE_LLM_API_KEY` 配置，不要写入仓库。本地 `extract-expert` 与后端结构化回退共用该密钥 |

并在 README 启动说明中写明：本地导入前必须设置 `ARCHIVE_LLM_API_KEY`；未设置时文件导入失败，提示未配置大模型。

- [ ] **Step 4: Verify configuration text**

Run:

```bash
rg "timeout-ms: 30000" backend/src/main/resources/application.yml backend/src/test/resources/application.yml
rg "ARCHIVE_LLM_API_KEY" docker-compose.yaml .env.example
```

Expected: 第一组无匹配；第二组在 Compose 和 `.env.example` 中都能看到 `ARCHIVE_LLM_API_KEY`

- [ ] **Step 5: Commit**

仅当用户明确要求提交时执行：

```bash
git add backend/src/main/java/com/archive/qianxun/QianxunProperties.java backend/src/main/resources/application.yml backend/src/test/resources/application.yml docker-compose.yaml qianxun-mocks/Dockerfile .env.example README.md
git commit -m "chore: raise Qianxun timeout and pass DeepSeek settings to mocks"
```

---

### Task 5: 为 CoreFlowIT 提供可启动的假 DeepSeek

**Files:**
- Create: `qianxun-mocks/fake-deepseek.js`
- Modify: `qianxun-mocks/extract-expert.test.js`
- Modify: `README.md`

**Interfaces:**
- Produces: `node fake-deepseek.js` 监听 `FAKE_DEEPSEEK_PORT`，默认 `18081`
- 假服务读取提示词中的 `source`，返回带邮箱的专家 JSON，保证 `CoreFlowIT` 仍能检索 `extract-core@example.com`
- 假服务只用于自动化测试，不作为运行时正则回退

- [ ] **Step 1: Write the failing test**

在 `qianxun-mocks/extract-expert.test.js` 末尾追加：

```javascript
const { extractFromFakePrompt } = require('./fake-deepseek')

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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd qianxun-mocks && npm test`

Expected: FAIL，报错包含 `Cannot find module './fake-deepseek'`

- [ ] **Step 3: Write minimal implementation**

创建 `qianxun-mocks/fake-deepseek.js`：

```javascript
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
      const prompt = messages.map((item) => String(item && item.content ? item.content : '')).join('\n')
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
```

`README.md` 的测试段改为：

```bash
# CoreFlowIT 使用假 DeepSeek，不访问外网
# 终端 1：
cd qianxun-mocks && npm run fake-llm

# 终端 2：
cd qianxun-mocks
# PowerShell:
# $env:ARCHIVE_LLM_BASE_URL='http://127.0.0.1:18081'; $env:ARCHIVE_LLM_API_KEY='test-key'; npm start

cd backend && mvn test
cd backend && mvn -Dtest=CoreFlowIT test
```

手工验收仍使用真实 `ARCHIVE_LLM_API_KEY`，不要把假服务用于导入测试简历。

- [ ] **Step 4: Run mock tests**

Run: `cd qianxun-mocks && npm test`

Expected: PASS，13 tests

同时把 `qianxun-mocks/Dockerfile` 的复制行改成：

```dockerfile
COPY server.js fake-deepseek.js ./
COPY lib ./lib
```

- [ ] **Step 5: Run CoreFlowIT against fake DeepSeek**

先确认 `platform-mocks` 在 `11010`。然后：

```bash
cd qianxun-mocks && npm run fake-llm
```

另开终端启动 mock，并设置：

```bash
ARCHIVE_LLM_BASE_URL=http://127.0.0.1:18081
ARCHIVE_LLM_API_KEY=test-key
```

再运行：

```bash
cd backend && mvn -Dtest=CoreFlowIT test
```

Expected: `CoreFlowIT` PASS，结构化抽取 `failed=0`

- [ ] **Step 6: Commit**

仅当用户明确要求提交时执行：

```bash
git add qianxun-mocks/fake-deepseek.js qianxun-mocks/extract-expert.test.js README.md
git commit -m "test: add fake DeepSeek for CoreFlowIT extract path"
```

---

### Task 6: 回归其他专家并核对运行时不再走正则

**Files:**
- Modify: `qianxun-mocks/server.js`（仅当 Step 1 发现残留正则函数）
- Test: `qianxun-mocks/extract-expert.test.js`

**Interfaces:**
- Consumes: Task 3 之后的 `server.js`
- Produces: 打标、本体建议、审核辅助仍返回原 mock JSON；`server.js` 不再包含 `personNameFrom` 或 `extractFromPrompt`

- [ ] **Step 1: Write the failing test**

在 `qianxun-mocks/extract-expert.test.js` 末尾追加：

```javascript
const fs = require('node:fs')
const path = require('node:path')

test('runtime server no longer contains regex extract helpers', () => {
  const source = fs.readFileSync(path.join(__dirname, 'server.js'), 'utf8')
  assert.equal(source.includes('personNameFrom'), false)
  assert.equal(source.includes('extractFromPrompt'), false)
  assert.equal(source.includes('extractWithLlm'), true)
})
```

- [ ] **Step 2: Run test to verify it fails or passes for the right reason**

Run: `cd qianxun-mocks && npm test`

Expected: 若 Task 3 已删除正则函数，本测试直接 PASS；若仍失败，按失败信息删除残留函数后重跑。

- [ ] **Step 3: Keep other experts unchanged**

确认 `server.js` 仍保留：

```javascript
  if (model === 'tag-expert') {
    return res.json(completion(model, JSON.stringify(tagFromPrompt(prompt))))
  }
  if (model === 'ontology-expert') {
    return res.json(completion(model, JSON.stringify(ontologyFromPrompt(prompt))))
  }
  if (model === 'review-expert') {
    return res.json(completion(model, JSON.stringify(reviewFromPrompt(prompt))))
  }
```

- [ ] **Step 4: Run mock tests and backend unit tests that stub Qianxun**

Run:

```bash
cd qianxun-mocks && npm test
cd ../backend && mvn -Dtest=FallbackExtractExpertTest,QianxunExtractExpertTest,ExtractServiceTest test
```

Expected: mock 测试 PASS，14 tests；上述后端单测 PASS。这些后端测试继续桩掉千寻 HTTP，不需要真实密钥。

- [ ] **Step 5: Commit**

仅当用户明确要求提交时执行：

```bash
git add qianxun-mocks/server.js qianxun-mocks/extract-expert.test.js
git commit -m "test: confirm runtime extract expert no longer uses regex"
```

---

## Self-Review

**Spec coverage**

- 第 4 节架构：Task 3 让 `extract-expert` 读正文并调用 DeepSeek，后端主流程不改。
- 第 5 节正文读取：Task 2 覆盖 DOCX、文本、结构化 records、缺文件、空正文。
- 第 6 节合同：Task 3 校验实体数组、补空数组、提示词带属性/关系/通联，并要求真实姓名。
- 第 7 节配置：Task 1 与 Task 4 覆盖环境变量、Compose、超时。
- 第 8 节失败处理：Task 3 覆盖无密钥、非 JSON、非实体数组；空内容和超时在 `extractWithLlm` 中失败。
- 第 9 节测试：Task 3 与 Task 5 使用假 DeepSeek；Task 6 回归后端单测。
- 第 10 节手工验收依赖真实密钥，计划在 README 中保留，不纳入无网自动化。

**Placeholder scan:** 无 TBD / TODO / “适当处理”。

**Type consistency:** `readLlmConfig`、`resolveSource`、`extractWithLlm`、`normalizeExpertJson`、`extractFromFakePrompt` 在后续任务中的名字与 Task 1–5 一致。
