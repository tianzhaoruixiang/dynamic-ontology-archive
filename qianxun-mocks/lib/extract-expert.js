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
      '只返回紧凑 JSON 对象，不要缩进和多余空白。字段必须是 persons、organizations、relations、personRelations、communications、unaligned。proposedProperties 可选。',
      'persons 和 organizations 的每个元素必须是实体对象，属性放在 properties 数组里。',
      'properties 每项包含 iri、value、confidence、evidence。已知属性的 iri 来自给定属性列表。',
      'relations 每项包含 personIndex、organizationIndex、property、confidence，下标从 0 开始。',
      'personRelations 每项包含 fromPersonIndex、toPersonIndex、fromIdentity、toIdentity、type、confidence、evidence。type 必须来自 relationTypes。',
      'communications 每项包含 subjectPersonIndex、peerPersonIndex、subjectIdentity、peerIdentity、channel、occurredAt、direction、durationSeconds、size、confidence、evidence。channel 必须来自 communicationChannels。',
      '姓名取材料中的真实人名，不得把个人简历、补充材料、基本信息等标题当作姓名。',
      'persons 的第一个人物必须是材料主体。',
      '机构名取真实机构名称。worksFor、affiliation、alumniOf、sourceDocument 等对象属性的 value 必须是档案 IRI；机构名写入 organizations，再用 relations 关联，不要把机构名填进对象属性。',
      '机构若原文出现税号、LEI、DUNS 或机构标识，必须写入 organizations 对应属性 taxID、leiCode、duns、identifier。',
      'relations.property 使用完整 IRI，例如 https://schema.org/worksFor。不要输出 sourceDocument。',
      '同一通联只从材料主体视角写一条。同名不同人不得仅凭姓名建立关系，必须依据证件号、邮箱或电话对齐。',
      'valueType 为 record 的属性是结构化记录。value 必须是对象或对象数组，字段名使用该属性 recordFields 中的 name，不要把整段履历写成字符串。',
      '教育经历写入 educationExperience，字段用 school、degree、major、startDate、endDate。工作单位和职务写入 workExperience，字段用 organization、title、startDate、endDate。同时把机构写入 organizations，并用 worksFor 或 alumniOf 关联。',
      '只抽取原文出现的事实，不编造。已经对齐的字段不要再放进 unaligned。'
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
        max_tokens: config.maxTokens || 16384,
        thinking: { type: 'disabled' },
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
    const choice = body && body.choices && body.choices[0] ? body.choices[0] : null
    const content = choice && choice.message ? choice.message.content : ''
    if (choice && choice.finish_reason === 'length') {
      throw fail('大模型返回的 JSON 被截断')
    }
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
