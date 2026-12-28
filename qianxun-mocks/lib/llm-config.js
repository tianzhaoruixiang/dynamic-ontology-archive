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
  const model = String(source.ARCHIVE_LLM_MODEL || 'deepseek-flash').trim()
  const timeoutMs = Number(source.ARCHIVE_LLM_TIMEOUT_MS || 60000)
  const maxTokens = Number(source.ARCHIVE_LLM_MAX_TOKENS || 16384)
  return {
    baseUrl: trimSlash(source.ARCHIVE_LLM_BASE_URL),
    apiKey,
    model: model || 'deepseek-flash',
    timeoutMs: Number.isFinite(timeoutMs) && timeoutMs > 0 ? timeoutMs : 60000,
    maxTokens: Number.isFinite(maxTokens) && maxTokens > 0 ? maxTokens : 16384,
    configured: Boolean(apiKey && (model || 'deepseek-flash'))
  }
}

module.exports = { readLlmConfig }
