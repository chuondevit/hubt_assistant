// Điều phối một cuộc gọi với HUBT Assistant.
// Cùng luồng dữ liệu với chat: mỗi lượt nói được gửi qua đúng endpoint chat
// (/api/v1/chat/sessions/{id}/messages) nên hội thoại thoại và chat dùng chung một phiên,
// chung lịch sử và chung ngữ cảnh hồ sơ đã đồng bộ.
// Ngôn ngữ: tự nhận biết tiếng Việt / tiếng Anh theo câu người dùng nói,
// nghe và đọc bằng đúng giọng của ngôn ngữ đó; người dùng có thể chọn tay.

import {
  EN_LANG,
  VI_LANG,
  browserLanguage,
  detectLanguage,
  languageTag,
  listenOnce,
  speechInSupported,
  speechOutSupported,
  speak,
  stopSpeaking,
} from './voice'

export const GREETING_TEXT =
  'Alo, AI tư vấn tuyển sinh Trường Đại học Kinh doanh và Công nghệ Hà Nội xin nghe ạ!'

export const GREETING_TEXT_EN =
  'Hello, this is the HUBT admissions assistant. How can I help you today?'

export const VOICE_ERROR_TEXT =
  'Xin lỗi, hiện tại em chưa kết nối được trợ lý. Bạn thử lại giúp em nhé.'

export const VOICE_ERROR_TEXT_EN =
  'Sorry, I cannot reach the assistant right now. Please try again.'

// Khi đọc to, bỏ phần ghi chú kỹ thuật của chế độ dữ liệu trực tiếp để câu nói tự nhiên.
function speakableReply(content) {
  const skip = [
    'Hiện backend đang ở chế độ',
    'Lý do kết nối:',
    'Khi cấu hình provider AI',
    'Dữ liệu đồng bộ trực tiếp từ hệ thống HUBT',
  ]

  return String(content || '')
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((line) => line && !skip.some((prefix) => line.startsWith(prefix)))
    .join('. ')
    .replace(/\.\s*\./g, '.')
}

const INITIAL_STATE = {
  status: 'idle',
  liveText: '',
  muted: false,
  seconds: 0,
  turns: 0,
  error: '',
  // 'auto' = tự nhận biết, 'vi' = tiếng Việt, 'en' = tiếng Anh
  language: 'vi',
  // Ngôn ngữ đã nhận biết ở lượt nói gần nhất ('vi' | 'en' | '')
  detectedLang: '',
}

export class VoiceCallSession {
  constructor({ ask } = {}) {
    this.ask = ask
    this.listeners = new Set()
    this.state = { ...INITIAL_STATE }
    this.active = false
    this.generation = 0
    this.mic = null
    this.clock = null
    this.retryTimer = null
    this.startedAt = 0
    this.spokenLang = ''
  }

  get supported() {
    return speechOutSupported() && speechInSupported()
  }

  subscribe(listener) {
    this.listeners.add(listener)
    return () => this.listeners.delete(listener)
  }

  getState() {
    return this.state
  }

  patch(next) {
    this.state = { ...this.state, ...next }
    this.listeners.forEach((listener) => listener(this.state))
  }

  // Ngôn ngữ dùng cho lượt nghe kế tiếp.
  listenLang() {
    const mode = this.state.language
    if (mode === 'vi' || mode === 'en') return languageTag(mode)
    if (this.spokenLang) return languageTag(this.spokenLang)
    return browserLanguage()
  }

  currentLangCode() {
    return String(this.listenLang()).toLowerCase().startsWith('en') ? 'en' : 'vi'
  }

  greetingText() {
    return this.currentLangCode() === 'en' ? GREETING_TEXT_EN : GREETING_TEXT
  }

  errorText() {
    return this.currentLangCode() === 'en' ? VOICE_ERROR_TEXT_EN : VOICE_ERROR_TEXT
  }

  setLanguage(mode) {
    const language = ['auto', 'vi', 'en'].includes(mode) ? mode : 'auto'
    if (language === this.state.language) return
    if (language !== 'auto') this.spokenLang = language
    this.patch({ language })
    if (this.active && this.state.status === 'listening') this.listen()
  }

  async start() {
    if (!this.supported) {
      this.patch({
        status: 'unsupported',
        error: 'Trình duyệt không hỗ trợ micro hoặc đọc giọng nói. Hãy dùng Chrome hoặc Edge bản mới.',
      })
      return
    }

    this.active = true
    this.spokenLang = ''
    const token = ++this.generation
    this.patch({ ...INITIAL_STATE, language: this.state.language, status: 'ringing' })
    this.startClock()

    await speak(this.greetingText(), { lang: this.listenLang() })

    if (!this.active || token !== this.generation) return
    this.listen()
  }

  startClock() {
    clearInterval(this.clock)
    this.startedAt = Date.now()
    this.clock = setInterval(() => {
      if (!this.active) return
      this.patch({ seconds: Math.floor((Date.now() - this.startedAt) / 1000) })
    }, 1000)
  }

  stopMic() {
    const mic = this.mic
    this.mic = null
    if (mic) mic.abort()
  }

  listen() {
    if (!this.active || this.state.muted) return

    this.stopMic()
    clearTimeout(this.retryTimer)
    this.patch({ status: 'listening', liveText: '' })

    const session = this
    const mic = listenOnce({
      lang: this.listenLang(),
      onPartial: (text) => {
        if (session.active) session.patch({ liveText: text })
      },
      onFinal: (text) => {
        session.mic = null
        session.handle(text)
      },
      onEnd: () => {
        session.mic = null
        if (session.active && session.state.status === 'listening') session.retry()
      },
      onError: (code) => {
        session.mic = null
        if (!session.active) return

        if (code === 'not-allowed' || code === 'service-not-allowed') {
          session.end('Trình duyệt chưa được cấp quyền dùng micro. Hãy cho phép micro rồi gọi lại.')
          return
        }

        if (code === 'audio-capture') {
          session.end('Không tìm thấy micro. Hãy kiểm tra thiết bị rồi gọi lại.')
          return
        }

        session.retry()
      },
    })

    if (!mic) {
      this.end('Trình duyệt không hỗ trợ nhận giọng nói.')
      return
    }

    this.mic = mic
  }

  retry() {
    clearTimeout(this.retryTimer)
    this.retryTimer = setTimeout(() => {
      if (this.active && this.state.status === 'listening') this.listen()
    }, 600)
  }

  async handle(text) {
    const content = String(text || '').trim()

    if (!content || !this.active) {
      this.listen()
      return
    }

    // Tự nhận biết ngôn ngữ của câu vừa nói; dùng cho câu trả lời và lượt nghe sau.
    const detected = detectLanguage(content)
    if (detected) this.spokenLang = detected

    const token = this.generation
    this.patch({
      status: 'thinking',
      liveText: '',
      detectedLang: this.state.language === 'auto' ? (detected || this.spokenLang || '') : this.state.language,
    })

    try {
      const reply = await this.ask(content)
      if (!this.active || token !== this.generation) return

      this.patch({ status: 'speaking', turns: this.state.turns + 1 })
      const said = speakableReply(reply && reply.content ? reply.content : '')
      // Ngôn ngữ của câu trả lời quyết định giọng đọc, và cũng là ngôn ngữ cho lượt nghe sau.
      const replyLang = detectLanguage(said)
      if (replyLang) this.spokenLang = replyLang
      await speak(said, { lang: 'auto' })
      if (!this.active || token !== this.generation) return

      this.listen()
    } catch (error) {
      if (!this.active) return

      this.patch({
        status: 'error',
        error: (error && error.message) || 'Trợ lý đang bận. Bạn thử lại sau.',
      })
      await speak(this.errorText(), { lang: this.listenLang() })
      if (!this.active || token !== this.generation) return

      this.patch({ status: 'listening', error: '' })
      this.listen()
    }
  }

  toggleMute() {
    const muted = !this.state.muted

    if (muted) {
      this.stopMic()
      stopSpeaking()
      clearTimeout(this.retryTimer)
      this.patch({ muted: true, status: 'muted', liveText: '' })
      return
    }

    this.patch({ muted: false })
    if (this.active) this.listen()
  }

  end(message = '') {
    this.active = false
    this.generation += 1
    this.stopMic()
    stopSpeaking()
    clearInterval(this.clock)
    clearTimeout(this.retryTimer)
    this.clock = null
    this.patch({ status: 'ended', liveText: '', error: message })
  }

  reset() {
    this.active = false
    this.generation += 1
    this.stopMic()
    stopSpeaking()
    clearInterval(this.clock)
    clearTimeout(this.retryTimer)
    this.clock = null
    this.patch({ ...INITIAL_STATE })
  }
}

export function isCallActive(status) {
  return ['ringing', 'listening', 'thinking', 'speaking', 'muted'].includes(status)
}

export function callStatusLabel(status) {
  switch (status) {
    case 'ringing':
      return 'Đang kết nối…'
    case 'listening':
      return 'Đang nghe bạn nói…'
    case 'thinking':
      return 'AI đang tra dữ liệu HUBT…'
    case 'speaking':
      return 'AI đang trả lời…'
    case 'muted':
      return 'Đã tắt micro'
    case 'ended':
      return 'Cuộc gọi đã kết thúc'
    case 'unsupported':
      return 'Trình duyệt chưa hỗ trợ'
    default:
      return 'Sẵn sàng gọi'
  }
}

export { VI_LANG }
