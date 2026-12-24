import {
  Bot,
  Mic,
  MicOff,
  Phone,
  PhoneOff,
  Volume2,
  X,
} from 'lucide-react'
import { useEffect, useRef } from 'react'
import {
  callStatusLabel,
  isCallActive,
} from '../../services/voiceCall'
import { hasVoiceFor } from '../../services/voice'
import './VoiceCallDialog.css'

function formatClock(total) {
  const minutes = Math.floor(total / 60)
  const seconds = total % 60
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`
}

export default function VoiceCallDialog({ open, call, messages = [], onClose }) {
  const endRef = useRef(null)
  const active = isCallActive(call.status)
  const recent = messages.slice(-6)
  // Giọng đọc đang thiếu trên máy này (Windows chỉ có giọng tiếng Anh, v.v.).
  const voiceMissing = !hasVoiceFor('vi') ? 'tiếng Việt' : (!hasVoiceFor('en') ? 'tiếng Anh' : '')

  useEffect(() => {
    if (open) endRef.current?.scrollIntoView({ behavior: 'smooth' })
  }, [open, messages.length, call.liveText, call.status])

  useEffect(() => {
    if (!open) return undefined

    const onKey = (event) => {
      if (event.key === 'Escape') onClose()
    }

    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [open, onClose])

  if (!open) return null

  return (
    <div className="a47-voice-overlay" role="dialog" aria-modal="true" aria-label="Gọi tư vấn HUBT Assistant">
      <section className="a47-voice-card">
        <header className="a47-voice-head">
          <span>Đàm thoại với HUBT Assistant</span>
          <button type="button" aria-label="Đóng cuộc gọi" onClick={onClose}>
            <X size={18} />
          </button>
        </header>

        <div className={`a47-voice-avatar ${active ? 'is-live' : ''} ${call.status === 'speaking' ? 'is-speaking' : ''}`}>
          <span className="a47-voice-ring" />
          <Bot size={40} strokeWidth={1.6} />
        </div>

        <h2>AI Tư vấn HUBT</h2>
        <p className={`a47-voice-status ${call.status}`} role="status">
          {call.supported ? callStatusLabel(call.status) : 'Trình duyệt chưa hỗ trợ'}
          {active ? <em> · {formatClock(call.seconds)}</em> : null}
        </p>

        {call.error ? <div className="a47-voice-error">{call.error}</div> : null}

        <div className="a47-voice-transcript" aria-live="polite">
          {!recent.length && !call.liveText ? (
            <p className="a47-voice-empty">
              Bấm nút gọi. AI sẽ chào, nghe câu hỏi của bạn rồi trả lời bằng giọng nói.
            </p>
          ) : null}

          {recent.map((message) => {
            const user = String(message.role).toUpperCase() === 'USER'
            return (
              <div key={message.id} className={`a47-voice-msg ${user ? 'user' : 'assistant'}`}>
                {user ? '🗣️ ' : '🤖 '}
                {String(message.content || '').replace(/[*_#>|]/g, '').slice(0, 260)}
                {String(message.content || '').length > 260 ? '…' : ''}
              </div>
            )
          })}

          {call.liveText ? <div className="a47-voice-msg user is-live">{call.liveText}</div> : null}
          <div ref={endRef} />
        </div>

        <div className="a47-voice-langs" role="group" aria-label="Ngôn ngữ đàm thoại">
          {[['auto', 'Tự nhận biết'], ['vi', 'Tiếng Việt'], ['en', 'English']].map(([code, label]) => (
            <button
              key={code}
              type="button"
              className={`a47-voice-lang ${call.language === code ? 'is-active' : ''}`}
              aria-pressed={call.language === code}
              onClick={() => call.setLanguage && call.setLanguage(code)}
            >
              {label}
            </button>
          ))}
        </div>

        <p className="a47-voice-detect">
          {call.language === 'auto'
            ? (call.detectedLang === 'en' ? 'Đã nhận biết: English' : call.detectedLang === 'vi' ? 'Đã nhận biết: Tiếng Việt' : 'Ngôn ngữ: tự nhận biết khi bạn nói')
            : (call.language === 'en' ? 'Đang dùng: English' : 'Đang dùng: Tiếng Việt')}
        </p>

        {voiceMissing ? (
          <p className="a47-voice-note is-warn">
            Máy chưa cài giọng đọc {voiceMissing}. Vào Settings → Time &amp; Language → Speech → Add voices để thêm.
          </p>
        ) : null}

        <div className="a47-voice-controls">
          {active ? (
            <>
              <button
                type="button"
                className={`a47-voice-btn ${call.muted ? 'is-warn' : 'is-soft'}`}
                onClick={call.toggleMute}
                aria-label={call.muted ? 'Bật micro' : 'Tắt micro'}
                title={call.muted ? 'Bật micro' : 'Tắt micro'}
              >
                {call.muted ? <MicOff size={22} /> : <Mic size={22} />}
              </button>

              <button
                type="button"
                className="a47-voice-btn is-end"
                onClick={call.end}
                aria-label="Kết thúc cuộc gọi"
                title="Kết thúc cuộc gọi"
              >
                <PhoneOff size={24} />
              </button>
            </>
          ) : (
            <button
              type="button"
              className="a47-voice-btn is-start"
              onClick={call.start}
              disabled={!call.supported}
              aria-label="Bắt đầu cuộc gọi"
              title="Bắt đầu cuộc gọi"
            >
              <Phone size={24} />
            </button>
          )}
        </div>

        <p className="a47-voice-note">
          <Volume2 size={13} />
          Cuộc gọi lưu vào cùng phiên chat: nói hay gõ tay đều chung một hội thoại và chung ngữ cảnh hồ sơ HUBT.
        </p>
      </section>
    </div>
  )
}
