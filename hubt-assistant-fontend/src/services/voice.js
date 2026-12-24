// Lớp giọng nói cho HUBT Assistant.
// Nhận giọng nói: Web Speech API (SpeechRecognition), tự nhận biết tiếng Việt / tiếng Anh.
// Trả lời bằng giọng: speechSynthesis, chọn giọng theo ngôn ngữ của câu.
// Không cần API key, không phát sinh chi phí, chạy ngay trong trình duyệt người dùng.

export const VI_LANG = 'vi-VN'
export const EN_LANG = 'en-US'

const VI_DIACRITICS = /[ăâđêôơưàáảãạằắẳẵặầấẩẫậèéẻẽẹềếểễệìíỉĩịòóỏõọồốổỗộờớởỡợùúủũụừứửữựỳýỷỹỵ]/g
const VI_WORDS = /\b(và|của|là|không|tôi|bạn|em|ạ|vâng|dạ|cho|hỏi|ngành|trường|tuyển sinh|học phí|điểm chuẩn|chỉ tiêu|bao nhiêu|như thế nào|được|nào|gì|học|sinh viên|đại học|xin chào|cảm ơn|năm|người|tư vấn|thông tin|hồ sơ|môn|tổ hợp|xét tuyển)\b/g
// Câu tiếng Việt gõ không dấu (thường gặp khi AI trả lời ngắn).
const VI_PLAIN_WORDS = /\b(khong|cua|la|toi|ban|em|cho|hoi|nganh|truong|tuyen sinh|hoc phi|diem chuan|chi tieu|bao nhieu|duoc|nao|gi|chao|cam on|xin|hoc|sinh vien|dai hoc|tu van|thong tin|ho so|xet tuyen|nam)\b/g
const EN_WORDS = /\b(the|is|are|am|was|were|what|how|which|who|when|where|why|please|tell|me|about|tuition|fee|fees|major|majors|school|university|i|you|we|my|your|can|could|should|would|do|does|did|and|of|for|with|to|in|on|at|by|admission|admissions|hello|hi|hey|thanks|thank|good|morning|list|compare|best|it|this|that|there|have|has|from|offer|program|programs|apply|student|students)\b/g

const VI_VOICE_NAMES = [/hoai\s*my/i, /hoài\s*my/i, /nam\s*minh/i, /linh/i, /mai/i, /google.*tiếng việt/i, /google.*vietnamese/i, /vietnamese/i]
const EN_VOICE_NAMES = [/google.*us.*english/i, /google.*english/i, /samantha/i, /aria/i, /jenny/i, /zira/i, /english.*united states/i, /english/i]

export function speechOutSupported() {
  return typeof window !== 'undefined'
    && 'speechSynthesis' in window
    && typeof window.SpeechSynthesisUtterance === 'function'
}

export function speechInSupported() {
  return typeof window !== 'undefined'
    && Boolean(window.SpeechRecognition || window.webkitSpeechRecognition)
}

/**
 * Tự nhận biết ngôn ngữ của một câu nói hoặc một câu trả lời.
 * Trả về 'vi', 'en' hoặc null khi câu quá ngắn để đoán.
 */
export function detectLanguage(text) {
  const value = String(text || '').toLowerCase().trim()
  if (!value) return null

  const viChars = (value.match(VI_DIACRITICS) || []).length
  const viWords = (value.match(VI_WORDS) || []).length
  const viPlain = (value.match(VI_PLAIN_WORDS) || []).length
  const enWords = (value.match(EN_WORDS) || []).length

  // Dấu tiếng Việt là bằng chứng mạnh nhất: có dấu thì gần như chắc chắn là tiếng Việt.
  const viScore = viChars * 3 + viWords * 2 + viPlain * 1.5
  const enScore = enWords * 2

  if (!viScore && !enScore) return null
  if (viChars >= 2 && viChars * 3 >= enScore) return 'vi'
  return enScore > viScore ? 'en' : 'vi'
}

/**
 * Ngôn ngữ của một câu nhỏ trong câu trả lời.
 * Chỉ đổi giọng khi câu có bằng chứng rõ, còn lại giữ ngôn ngữ chung của cả câu trả lời.
 */
function chunkLanguage(chunk, fallback) {
  const value = String(chunk || '').toLowerCase()
  const viChars = (value.match(VI_DIACRITICS) || []).length
  if (viChars) return 'vi'

  const viWords = (value.match(VI_WORDS) || []).length + (value.match(VI_PLAIN_WORDS) || []).length
  const enWords = (value.match(EN_WORDS) || []).length

  if (viWords > enWords) return 'vi'
  if (enWords >= 2 && enWords > viWords) return 'en'
  return fallback
}

export function languageTag(lang) {
  return String(lang || '').toLowerCase().startsWith('en') ? EN_LANG : VI_LANG
}

export function browserLanguage() {
  if (typeof navigator === 'undefined') return VI_LANG
  return String(navigator.language || '').toLowerCase().startsWith('en') ? EN_LANG : VI_LANG
}

let voicesCache = []

function refreshVoices() {
  if (!speechOutSupported()) return voicesCache
  const list = window.speechSynthesis.getVoices() || []
  if (list.length) voicesCache = list
  return voicesCache
}

if (speechOutSupported()) {
  refreshVoices()
  try {
    window.speechSynthesis.onvoiceschanged = refreshVoices
  } catch {
    // Trình duyệt không cho gán handler, danh sách giọng sẽ tự nạp ở lần đọc đầu.
  }
}

export function pickVoice(lang) {
  const wantEnglish = languageTag(lang) === EN_LANG
  const voices = refreshVoices()
  const prefix = wantEnglish ? 'en' : 'vi'
  const matches = voices.filter((voice) => String(voice.lang || '').toLowerCase().startsWith(prefix))
  if (!matches.length) return null

  const preferred = wantEnglish ? EN_VOICE_NAMES : VI_VOICE_NAMES
  for (const pattern of preferred) {
    const match = matches.find((voice) => pattern.test(voice.name || ''))
    if (match) return match
  }

  return matches.find((voice) => /google/i.test(voice.name || '')) || matches[0]
}

export function pickVietnameseVoice() {
  return pickVoice('vi')
}

/** Máy có giọng đọc của ngôn ngữ này không. */
export function hasVoiceFor(lang) {
  return Boolean(pickVoice(lang))
}

// Bỏ markdown, link, emoji và bullet để câu đọc tự nhiên, không đọc ký tự lạ.
export function cleanForSpeech(value) {
  return String(value || '')
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/`([^`]*)`/g, '$1')
    .replace(/!?\[([^\]]*)\]\([^)]*\)/g, '$1')
    .replace(/https?:\/\/\S+/g, ' ')
    .replace(/^#{1,6}\s+/gm, '')
    .replace(/^\s*(?:[-•·]|\d+[.)])\s+/gm, '')
    .replace(/[*_#>|]+/g, ' ')
    .replace(/[\u{1F300}-\u{1FAFF}\u{2600}-\u{27BF}\u{FE0F}]/gu, ' ')
    .replace(/\s+/g, ' ')
    .trim()
}

function splitLongSentence(sentence, limit) {
  if (sentence.length <= limit) return [sentence]

  const parts = sentence.match(/[^,;:]+[,;:]*\s*/g) || [sentence]
  const out = []
  let current = ''

  for (const part of parts) {
    if (current && (current + part).length > limit) {
      out.push(current.trim())
      current = part
    } else {
      current += part
    }
  }

  if (current.trim()) out.push(current.trim())
  return out
}

// Mỗi câu là một đoạn đọc riêng, để câu tiếng Việt và câu tiếng Anh trong cùng
// một câu trả lời được đọc bằng đúng giọng của ngôn ngữ đó.
function chunkForSpeech(text, limit = 170) {
  // Giữ số như 9.840.000 là một khối, không cắt câu ở dấu chấm giữa số.
  const safe = text.replace(/(\d)\.(\d)/g, '$1\u0001$2')
  const sentences = safe.match(/[^.!?;:]+[.!?;:]*\s*/g) || [safe]

  const result = []
  for (const sentence of sentences) {
    const trimmed = sentence.replace(/\u0001/g, '.').trim()
    if (trimmed) result.push(...splitLongSentence(trimmed, limit).filter(Boolean))
  }

  return result.length ? result : [text]
}

let generation = 0
let currentFinish = null

export function stopSpeaking() {
  generation += 1
  if (speechOutSupported()) {
    try {
      window.speechSynthesis.cancel()
    } catch {
      // bỏ qua: một số trình duyệt báo lỗi khi không có utterance nào.
    }
  }
  if (currentFinish) {
    const finish = currentFinish
    currentFinish = null
    finish(false)
  }
}

/**
 * Đọc to một đoạn văn bản.
 * lang: 'auto' (tự nhận biết theo câu), 'vi' hoặc 'en'.
 * Trả về Promise<boolean>: true khi đọc xong, false khi bị dừng hoặc không hỗ trợ.
 */
export function speak(text, { onStart, onEnd, rate = 1, lang = 'auto' } = {}) {
  const content = cleanForSpeech(text)

  if (!content || !speechOutSupported()) {
    if (onEnd) onEnd(false)
    return Promise.resolve(false)
  }

  stopSpeaking()
  const token = generation

  return new Promise((resolve) => {
    let settled = false
    const finish = (ok) => {
      if (settled) return
      settled = true
      if (currentFinish === finish) currentFinish = null
      if (onEnd) onEnd(ok)
      resolve(ok)
    }
    currentFinish = finish

    // Ngôn ngữ chung của câu trả lời: 'vi' hoặc 'en'.
    const explicit = lang === 'auto' ? null : (languageTag(lang) === EN_LANG ? 'en' : 'vi')
    const fallback = explicit || detectLanguage(content) || (languageTag(browserLanguage()) === EN_LANG ? 'en' : 'vi')
    const chunks = chunkForSpeech(content)
    const voiceCache = {}
    const voiceFor = (code) => {
      if (!(code in voiceCache)) {
        const tag = languageTag(code)
        voiceCache[code] = { tag, voice: pickVoice(tag) }
      }
      return voiceCache[code]
    }
    let position = 0

    const next = () => {
      if (token !== generation) return

      if (position >= chunks.length) {
        finish(true)
        return
      }

      const chunk = chunks[position]
      const { tag, voice } = voiceFor(chunkLanguage(chunk, fallback))

      const utterance = new window.SpeechSynthesisUtterance(chunk)
      utterance.lang = tag
      utterance.rate = rate
      if (voice) utterance.voice = voice
      if (position === 0 && onStart) utterance.onstart = () => onStart()
      utterance.onend = () => {
        position += 1
        next()
      }
      utterance.onerror = () => finish(false)

      try {
        window.speechSynthesis.speak(utterance)
      } catch {
        finish(false)
      }
    }

    next()
  })
}

/**
 * Nghe một câu nói. Trả về bộ điều khiển { stop, abort } hoặc null nếu trình duyệt không hỗ trợ.
 */
export function listenOnce({ lang = VI_LANG, onPartial, onFinal, onEnd, onError } = {}) {
  const Impl = typeof window !== 'undefined'
    ? (window.SpeechRecognition || window.webkitSpeechRecognition)
    : null

  if (!Impl) return null

  const recognition = new Impl()
  recognition.lang = lang
  recognition.continuous = false
  recognition.interimResults = true
  recognition.maxAlternatives = 1

  let finalText = ''
  let closed = false

  recognition.onresult = (event) => {
    let interim = ''
    for (let i = event.resultIndex; i < event.results.length; i += 1) {
      const result = event.results[i]
      const transcript = result[0] ? result[0].transcript : ''
      if (result.isFinal) finalText += ` ${transcript}`
      else interim += transcript
    }
    const text = (finalText || interim).trim()
    if (text && onPartial) onPartial(text)
  }

  recognition.onerror = (event) => {
    if (onError) onError(event && event.error ? event.error : 'unknown')
  }

  recognition.onend = () => {
    if (closed) return
    closed = true
    const text = finalText.trim()
    if (text) {
      if (onFinal) onFinal(text)
    } else if (onEnd) {
      onEnd('')
    }
  }

  try {
    recognition.start()
  } catch {
    return null
  }

  return {
    stop: () => {
      try {
        recognition.stop()
      } catch {
        // bỏ qua
      }
    },
    abort: () => {
      closed = true
      try {
        recognition.abort()
      } catch {
        // bỏ qua
      }
    },
  }
}
