# Hướng dẫn cấu hình AI (Groq + Gemini)

Trợ lý HUBT dùng 2 khóa miễn phí và chia việc tự động:

| Loại câu hỏi | Model chạy trước | Model dự phòng |
| --- | --- | --- |
| Tra cứu ngắn: học phí, điểm chuẩn, tổ hợp, chỉ tiêu, ngành | Groq `llama-3.3-70b-versatile` | Gemini |
| Cần phân tích: DISC, so sánh ngành, lộ trình, tư vấn cá nhân | Gemini `gemini-flash-lite-latest` | Groq |

Khi một model lỗi (429 hết hạn mức, 5xx, quá thời gian), hệ thống tự gọi model còn lại.
Không có khóa nào thì trả lời bằng dữ liệu HUBT trực tiếp.

## Cách 1: Chạy bằng script (khuyến nghị)

```powershell
cd hubt_assistant_git\hubt-assistant-backend
.\start-backend-ai.ps1
```

Script hỏi 2 khóa, giữ khóa trong phiên PowerShell, và đặt `AI_PROVIDER=auto`.

## Cách 2: Đặt biến môi trường

PowerShell (chỉ phiên hiện tại):

```powershell
$env:GROQ_API_KEY   = "gsk_..."
$env:GEMINI_API_KEY = "AIza..."
$env:AI_PROVIDER    = "auto"
cd hubt_assistant_git\hubt-assistant-backend
mvn spring-boot:run
```

Biến môi trường bền (mở lại terminal vẫn còn):

```powershell
setx GROQ_API_KEY "gsk_..."
setx GEMINI_API_KEY "AIza..."
```

## Cách 3: Ghi vào file cấu hình (chỉ máy cá nhân)

Sửa `hubt-assistant-backend/src/main/resources/application.properties`:

```properties
ai.groq.api-key=gsk_...
ai.gemini.api-key=AIza...
```

Không commit file này khi đã có khóa thật.

## Tên biến môi trường

| Biến | Ý nghĩa | Mặc định |
| --- | --- | --- |
| `AI_PROVIDER` | `auto`, `groq`, `gemini`, ... | `auto` |
| `GROQ_API_KEY` | Khóa Groq | trống |
| `GROQ_MODEL` | Model Groq | `llama-3.3-70b-versatile` |
| `GROQ_MAX_INPUT_CHARS` | Giới hạn ký tự ngữ cảnh gửi Groq | `9000` |
| `GEMINI_API_KEY` | Khóa Gemini | trống |
| `GEMINI_MODEL` | Model Gemini | `gemini-flash-lite-latest` |

## Lấy khóa miễn phí

- Groq: https://console.groq.com/keys
- Gemini: https://aistudio.google.com/apikey

## Kiểm tra nhanh

1. Chạy backend, hỏi "Học phí ngành Công nghệ thông tin?" -> log có `HUBT Groq model=...`.
2. Hỏi "Phân tích DISC giúp em nên chọn ngành nào?" -> log có `HUBT Gemini model=...`.
3. Nếu thấy `HUBT AI fallback` thì khóa sai, hết hạn mức, hoặc mất mạng.
