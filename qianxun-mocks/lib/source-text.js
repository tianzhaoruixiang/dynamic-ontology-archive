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
