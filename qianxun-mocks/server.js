'use strict'

const express = require('express')
const cors = require('cors')
const multer = require('multer')

const PORT = Number(process.env.PORT || 18080)
const upload = multer({ storage: multer.memoryStorage() })
const files = new Map()

const MODELS = [
  { id: 'extract-expert', object: 'model' },
  { id: 'tag-expert', object: 'model' },
  { id: 'ontology-expert', object: 'model' },
  { id: 'review-expert', object: 'model' }
]

const app = express()
app.use(cors())
app.use(express.json({ limit: '10mb' }))

app.get('/QianXunService/v1/models', (_req, res) => {
  res.json({ object: 'list', data: MODELS })
})

app.post('/QianXunService/data/files/upload', upload.single('file'), (req, res) => {
  const userId = String(req.headers.userid || '')
  if (!userId) {
    return res.status(400).json({ error: 'missing userId' })
  }
  const file = req.file
  if (!file) {
    return res.status(400).json({ error: 'missing file' })
  }
  const fileId = `file-${userId}-${Date.now()}`
  files.set(fileId, {
    userId,
    filename: file.originalname,
    content: file.buffer.toString('utf8')
  })
  res.json({ code: 0, data: { fileId, id: fileId, filename: file.originalname }, message: 'success' })
})

app.post('/QianXunService/v1/chat/completions', (req, res) => {
  const userId = String(req.headers.userid || '')
  if (!userId) {
    return res.status(400).json({ error: 'missing userId' })
  }
  const body = req.body || {}
  if (Object.prototype.hasOwnProperty.call(body, 'spaceId')) {
    return res.status(400).json({ error: 'spaceId is not allowed' })
  }
  if (body.stream === true) {
    return res.status(400).json({ error: 'stream must be false' })
  }
  const model = String(body.model || '')
  if (!MODELS.some((item) => item.id === model)) {
    return res.status(404).json({ error: `unknown model ${model}` })
  }
  const prompt = readPrompt(body)
  if (prompt.includes('FAIL_EXPERT')) {
    return res.status(500).json({ error: 'expert failed' })
  }
  if (prompt.includes('NON_JSON')) {
    return res.json(completion(model, 'not-json'))
  }
  if (model === 'tag-expert') {
    return res.json(completion(model, JSON.stringify(tagFromPrompt(prompt))))
  }
  if (model === 'ontology-expert') {
    return res.json(completion(model, JSON.stringify(ontologyFromPrompt(prompt))))
  }
  if (model === 'review-expert') {
    return res.json(completion(model, JSON.stringify(reviewFromPrompt(prompt))))
  }
  if (model !== 'extract-expert') {
    return res.json(completion(model, JSON.stringify({ suggestion: 'noop' })))
  }
  res.json(completion(model, JSON.stringify(extractFromPrompt(prompt))))
})

function readPrompt(body) {
  const messages = Array.isArray(body.messages) ? body.messages : []
  return messages.map((item) => String(item && item.content ? item.content : '')).join('\n')
}

function completion(model, content) {
  return {
    id: `chatcmpl-${Date.now()}`,
    object: 'chat.completion',
    model,
    choices: [
      {
        index: 0,
        message: { role: 'assistant', content },
        finish_reason: 'stop'
      }
    ]
  }
}

function extractSource(prompt) {
  const fileMatch = prompt.match(/"fileId"\s*:\s*"([^"]+)"/)
  if (fileMatch && files.has(fileMatch[1])) {
    return files.get(fileMatch[1]).content
  }
  const texts = []
  const textPattern = /"text"\s*:\s*"((?:\\.|[^"\\])*)"/g
  let match
  while ((match = textPattern.exec(prompt))) {
    texts.push(match[1].replace(/\\n/g, '\n').replace(/\\"/g, '"'))
  }
  return texts.length ? texts.join('\n') : prompt
}

function personNameFrom(source) {
  const stop = new Set(['简历', '人物', '档案', '机构', '任职', '验收', '显示', '附加', '基本', '信息', '联系', '方式', '抽取', '导入'])
  const matches = source.match(/[\u4e00-\u9fa5]{2,4}/g) || []
  return matches.find((item) => !stop.has(item)) || null
}

function extractFromPrompt(prompt) {
  const source = extractSource(prompt)
  const emailMatch = source.match(/[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}/i)
  const phoneMatch = source.match(/(?<!\d)1\d{10}(?!\d)/)
  const nameMatch = personNameFrom(source)
  const orgMatch = source.match(/(?:任职于|就职于|毕业于)?([\u4e00-\u9fa5A-Za-z0-9]{2,16}(?:机构|公司|大学|研究所|集团))/)
  const persons = []
  const organizations = []
  const relations = []
  if (emailMatch || phoneMatch || nameMatch) {
    const properties = []
    if (nameMatch) {
      properties.push(prop('https://schema.org/name', nameMatch, 0.95, nameMatch))
    }
    if (emailMatch) {
      properties.push(prop('https://schema.org/email', emailMatch[0], 0.95, emailMatch[0]))
    }
    if (phoneMatch) {
      properties.push(prop('https://schema.org/telephone', phoneMatch[0], 0.95, phoneMatch[0]))
    }
    persons.push({ properties })
  }
  if (orgMatch) {
    const orgName = orgMatch[1] || orgMatch[0]
    organizations.push({
      properties: [prop('https://schema.org/name', orgName, 0.95, orgName)]
    })
    if (persons.length) {
      relations.push({
        personIndex: 0,
        organizationIndex: 0,
        property: 'https://schema.org/worksFor',
        confidence: 0.95
      })
    }
  }
  return { persons, organizations, relations, unaligned: [] }
}

function prop(iri, value, confidence, evidence) {
  return { iri, value, confidence, evidence }
}

function tagFromPrompt(prompt) {
  if (prompt.includes('LOW_CONFIDENCE')) {
    return { tags: [{ name: '待审核标签', newTag: true, confidence: 0.4, evidence: 'low' }] }
  }
  const nameMatch = prompt.match(/[\u4e00-\u9fa5]{2,4}/)
  const tags = []
  if (nameMatch) {
    tags.push({ name: '重点关注', newTag: true, confidence: 0.95, evidence: nameMatch[0] })
  } else {
    tags.push({ name: '自动标签', newTag: true, confidence: 0.95, evidence: 'archive' })
  }
  return { tags }
}

function ontologyFromPrompt(prompt) {
  return {
    suggestions: [
      {
        action: 'add',
        type: prompt.includes('Organization') ? 'Organization' : 'Person',
        iri: 'https://archive.local/ontology/archive#riskLevel',
        label: '风险等级',
        valueType: 'string',
        reason: '原文出现风险描述，建议新增属性，不直接发布'
      }
    ]
  }
}

function reviewFromPrompt(prompt) {
  return {
    decision: prompt.includes('reject') ? 'reject' : 'approve',
    reason: '审核辅助仅提供建议，不代替人工审核',
    confidence: 0.82
  }
}

app.listen(PORT, '0.0.0.0', () => {
  console.log(`[qianxun-mocks] listening on http://0.0.0.0:${PORT}`)
})
