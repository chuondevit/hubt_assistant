import { useEffect, useRef, useState } from 'react'
import { VoiceCallSession } from '../services/voiceCall'

/**
 * Hook bọc VoiceCallSession.
 * ask(text) phải là chính hàm gửi tin nhắn của trang chat, để giọng nói và chat
 * dùng chung một phiên, một lịch sử và một ngữ cảnh.
 */
export default function useVoiceCall(ask) {
  const askRef = useRef(ask)
  askRef.current = ask

  const sessionRef = useRef(null)
  if (!sessionRef.current) {
    sessionRef.current = new VoiceCallSession({
      ask: (text) => askRef.current(text),
    })
  }

  const [state, setState] = useState(() => sessionRef.current.getState())

  useEffect(() => sessionRef.current.subscribe(setState), [])

  useEffect(() => () => {
    sessionRef.current.reset()
  }, [])

  const session = sessionRef.current

  return {
    ...state,
    supported: session.supported,
    start: () => session.start(),
    end: () => session.end(),
    toggleMute: () => session.toggleMute(),
    setLanguage: (mode) => session.setLanguage(mode),
    reset: () => session.reset(),
  }
}
