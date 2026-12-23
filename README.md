# HUBT Assistant — AI & DISC Career Orientation

Hệ thống hỗ trợ tư vấn tuyển sinh và định hướng chọn ngành học cho thí sinh Trường Đại học Kinh doanh và Công nghệ Hà Nội (HUBT).

**Phiên bản:** V5.4 | **Repository:** [chuondevit/hubt_assistant](https://github.com/chuondevit/hubt_assistant)

> Sản phẩm nghiên cứu và hỗ trợ ra quyết định. Điểm phù hợp ngành là chỉ số tham khảo, không phải xác suất trúng tuyển hay kết luận nghề nghiệp.

## 1. Chức năng

- Tra cứu danh mục ngành, tổ hợp, học phí và thông tin tuyển sinh HUBT.
- Quản lý tài khoản, hồ sơ học tập, sở thích và ảnh đại diện.
- Đánh giá DISC, lưu kết quả cá nhân.
- Khuyến nghị ngành theo học lực, DISC và sở thích; giải thích kết quả.
- Trợ lý hội thoại AI truy xuất dữ liệu tuyển sinh và gọi OpenRouter.
- Quản trị ngành, trọng số, tuyển sinh, tài khoản và bài kiểm tra.
- Nghiên cứu Machine Learning: Linear Regression, Random Forest, Gradient Boosting; dữ liệu tham chiếu UCI, Đại học Giáo dục – ĐHQG Hà Nội và mô phỏng có ghi rõ phạm vi.

## 2. Kiến trúc và công nghệ

| Thành phần | Công nghệ |
| --- | --- |
| Frontend | React, Vite, Axios |
| Backend | Java 17, Spring Boot 3.5.4, Spring Security, JPA/JDBC |
| Cơ sở dữ liệu | PostgreSQL, schema `hubt` |
| Xác thực | JWT |
| AI hội thoại | OpenRouter API |
| Khôi phục mật khẩu | Gmail SMTP |
| Nghiên cứu ML | Python, NumPy, Pandas, scikit-learn |

```mermaid
flowchart LR
    U[Thí sinh / Quản trị viên] --> F[React - Vite]
    F -->|REST API / JSON| B[Spring Boot]
    B --> P[(PostgreSQL)]
    B --> R[Recommendation Engine]
    B --> A[OpenRouter]
    M[Python ML ngoại tuyến] --> J[Kết quả nghiên cứu JSON]
    J --> F
```

```text
hubt_assistant/
├── hubt-assistant-backend/    # Java, REST API và tài nguyên nghiên cứu
├── hubt-assistant-fontend/    # Giao diện React, public, src
├── ml/                       # Mã nguồn huấn luyện và kết quả nghiên cứu
├── .gitignore
└── README.md
```

Tên thư mục frontend hiện tại là `hubt-assistant-fontend` (giữ nguyên như repository).

## 3. Yêu cầu môi trường

- Git, JDK 17 trở lên, Maven 3.9 trở lên.
- Node.js 20 hoặc 22 LTS và npm.
- PostgreSQL 18 (khuyến nghị cùng phiên bản với bản sao lưu); cổng mặc định 5432.
- Python 3.10 trở lên (khuyến nghị 3.12 hoặc 3.13) khi cần huấn luyện lại.
- Tài khoản Gmail với App Password khi sử dụng gửi OTP; API key OpenRouter khi sử dụng AI hội thoại.

Kiểm tra bằng PowerShell:

```powershell
git --version
java -version
mvn -v
node -v
npm -v
py -3 --version
```

## 4. Lấy mã nguồn

Nếu V5.4 đang ở nhánh `update-v54`:

```powershell
git clone -b update-v54 https://github.com/chuondevit/hubt_assistant.git
cd hubt_assistant
```

Nếu V5.4 đã được merge vào `main`, thay `update-v54` bằng `main`.

Đối với bản clone đã có, đứng đúng nhánh rồi dùng `git pull --ff-only`. Không kéo ghép một repository được git init độc lập vào nhánh đã có lịch sử khác.

## 5. Cài đặt cơ sở dữ liệu

Mã nguồn Git **không chứa database đang chạy**, vì vậy cần phục hồi bản sao lưu được người quản trị cung cấp (ưu tiên dữ liệu demo đã loại bỏ thông tin cá nhân). Không import database chứa hồ sơ thật vào máy không được cấp quyền.

Ví dụ PowerShell khi đã cài PostgreSQL 18 ở đường dẫn mặc định. Đặt tệp `hubt_assistant.backup` trong Downloads.

### 5.1. Tạo database trống

```powershell
& "C:\Program Files\PostgreSQL\18\bin\createdb.exe" -h localhost -p 5432 -U postgres -W hubt_assistant
```

Nếu database đã tồn tại, **không xóa database đang sử dụng**. Hãy dùng database trống khác và sửa JDBC URL tương ứng.

### 5.2. Phục hồi backup Custom

```powershell
& "C:\Program Files\PostgreSQL\18\bin\pg_restore.exe" -h localhost -p 5432 -U postgres -W -d hubt_assistant --no-owner --no-privileges --single-transaction --exit-on-error "$env:USERPROFILE\Downloads\hubt_assistant.backup"
```

Chỉ chạy lệnh vào database mới/trống. Với tài khoản ứng dụng không phải `postgres`, cần cấu hình owner hoặc quyền truy cập schema/tables phù hợp.

Để kiểm tra sau restore:

```sql
SELECT current_database();
SELECT COUNT(*) FROM hubt.majors;
SELECT COUNT(*) FROM hubt.major_disc_profiles;
SELECT COUNT(*) FROM hubt.major_academic_requirements;
```

### 5.3. Backup từ máy đang chạy (dành cho người quản trị)

```powershell
& "C:\Program Files\PostgreSQL\18\bin\pg_dump.exe" -h localhost -p 5432 -U postgres -d hubt_assistant -F c -W -f "$env:USERPROFILE\Downloads\hubt_assistant.backup"
```

Backup toàn database có thể chứa dữ liệu cá nhân. Không commit hoặc đăng công khai. Chia sẻ có kiểm soát và dùng bản demo đã khử thông tin cá nhân cho nhóm kiểm thử khi có thể. File ảnh trong `uploads/` có thể cần sao lưu riêng; database chỉ chứa đường dẫn.

## 6. Cấu hình Backend (chỉ trên máy cá nhân)

Tạo `hubt-assistant-backend/src/main/resources/application.properties`. Nếu bạn có file cấu hình đang chạy ổn định, ưu tiên giữ nguyên file đó và chỉ sửa kết nối database của máy mới.

Mẫu dưới đây sử dụng biến môi trường thay vì ghi mật khẩu thật:

```properties
spring.application.name=hubt-assistant-backend
server.port=8080

spring.datasource.url=jdbc:postgresql://localhost:5432/hubt_assistant
spring.datasource.username=${HUBT_DB_USER}
spring.datasource.password=${HUBT_DB_PASSWORD}
spring.jpa.hibernate.ddl-auto=validate
spring.jpa.properties.hibernate.default_schema=hubt
spring.jpa.open-in-view=false
spring.flyway.enabled=false
spring.sql.init.mode=never

app.jwt.secret=${JWT_SECRET}
app.jwt.access-token-expiration=900000
app.jwt.refresh-token-expiration=604800000
app.storage.upload-dir=uploads

spring.mail.host=smtp.gmail.com
spring.mail.port=587
spring.mail.username=${MAIL_USERNAME}
spring.mail.password=${MAIL_PASSWORD}
spring.mail.properties.mail.smtp.auth=true
spring.mail.properties.mail.smtp.starttls.enable=true
spring.mail.properties.mail.smtp.starttls.required=true
spring.mail.properties.mail.smtp.connectiontimeout=10000
spring.mail.properties.mail.smtp.timeout=10000
spring.mail.properties.mail.smtp.writetimeout=10000
app.auth.password-reset-otp-expiration=300000
app.auth.password-reset-session-expiration=600000
app.auth.password-reset-max-attempts=5

ai.provider=openrouter
ai.openrouter.model=openrouter/free
ai.share-candidate-profile=false
```

Mẫu này giả định schema đã được phục hồi đầy đủ và tương thích phiên bản. Không chuyển sang `ddl-auto=create` để chữa lỗi database, vì có thể làm mất dữ liệu. Cổng và tên database phải khớp máy đang sử dụng.

### 6.1. Nhập thông tin JDBC

Mở một Terminal PowerShell trong thư mục backend. Nếu dùng mẫu trên, khởi tạo 2 biến JDBC (thực hiện cùng Terminal chạy Maven):

```powershell
$env:HUBT_DB_USER = Read-Host "Nhap PostgreSQL username"
$p = Read-Host "Nhap PostgreSQL password" -AsSecureString
$env:HUBT_DB_PASSWORD = [System.Net.NetworkCredential]::new("", $p).Password
Remove-Variable p -ErrorAction SilentlyContinue
```

### 6.2. Nhập Gmail, OpenRouter API Key, JWT và chạy Backend

Nếu Terminal đang ở thư mục gốc, chạy lệnh sau. Nếu đã ở thư mục backend, bỏ qua lệnh `cd` này:

```powershell
cd hubt-assistant-backend
```

Chạy các lệnh bên dưới trong cùng phiên PowerShell với biến JDBC (nếu file cấu hình yêu cầu):

```powershell
$env:MAIL_USERNAME = Read-Host "Nhap Gmail"

foreach ($name in @("MAIL_PASSWORD", "OPENROUTER_API_KEY", "JWT_SECRET")) {
    if (-not [Environment]::GetEnvironmentVariable($name, "Process")) {
        $p = Read-Host "Nhap $name" -AsSecureString
        [Environment]::SetEnvironmentVariable(
            $name,
            [System.Net.NetworkCredential]::new("", $p).Password,
            "Process"
        )
    }
}

mvn spring-boot:run
```

| Biến | Nội dung |
| --- | --- |
| MAIL_USERNAME | Gmail được cấu hình gửi OTP |
| MAIL_PASSWORD | Gmail App Password, không phải mật khẩu đăng nhập thông thường |
| OPENROUTER_API_KEY | API key do tài khoản OpenRouter của người chạy tạo |
| JWT_SECRET | Khóa bí mật ngẫu nhiên đủ mạnh, tối thiểu 32 byte khi mã nguồn dùng HMAC |

Có thể tạo JWT riêng cho máy thử nghiệm trong PowerShell mà không in khóa ra màn hình:

```powershell
$bytes = New-Object byte[] 48
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$env:JWT_SECRET = [Convert]::ToBase64String($bytes)
$rng.Dispose()
Remove-Variable bytes,rng
```

Thay đổi JWT secret sẽ làm token cũ mất hiệu lực, người dùng cần đăng nhập lại. Không tự đổi khóa trong môi trường đang vận hành. Luôn giữ khóa trong nơi lưu trữ bí mật phù hợp nếu cần sử dụng lại.

Đường dẫn backend mặc định: <http://localhost:8080>. Sau khi Tomcat khởi động thành công, giữ Terminal backend chạy.

## 7. Chạy Frontend

Mở **Terminal thứ hai** tại thư mục gốc repository:

```powershell
cd hubt-assistant-fontend
npm ci
npm run dev -- --port 5173 --strictPort
```

Truy cập <http://localhost:5173>.

Vite chuyển tiếp API tới backend cổng 8080 theo cấu hình mặc định của dự án.

Kiểm tra build frontend:

```powershell
npm run build
```

Nếu đang chạy một bản khác, dừng tiến trình cũ trước khi khởi động lại để tránh trùng cổng.

## 8. Machine Learning

### 8.1. Xem các kết quả đã huấn luyện

Không cần cài Python chỉ để xem snapshot kết quả đã được đóng gói hoặc sử dụng bộ gợi ý theo trọng số. Giữ nguyên các tài nguyên:

- `hubt-assistant-backend/src/main/resources/research/`
- `hubt-assistant-fontend/public/research/`
- `ml/runs/demo/`
- Mã nguồn, tài liệu nguồn và kết quả của `ml/public_research/`, `ml/vnu_research/`.

Kết quả VNU chỉ được hiển thị khi file kết quả hợp lệ đã được huấn luyện/xuất vào frontend.

### 8.2. Huấn luyện lại dữ liệu Việt Nam

Tải `Database paper.xlsx` từ [Mendeley Data](https://data.mendeley.com/datasets/23ppcdbmhc/1) hoặc sử dụng file gốc đã tải hợp lệ.

Tại thư mục gốc repository:

```powershell
py -3 .\ml\vnu_research\run_vnu.py "$env:USERPROFILE\Downloads\Database paper.xlsx"
```

Script tạo môi trường Python riêng, cài requirements, kiểm tra dữ liệu và huấn luyện/đánh giá mô hình. Kết quả chính: `ml/vnu_research/results/vnu-metrics.json`; đồng thời xuất snapshot cho frontend.

### 8.3. Huấn luyện lại mô phỏng và UCI

Tại thư mục gốc repository:

```powershell
cd ml
py -3 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt

# Mô phỏng (không phải dữ liệu sinh viên HUBT)
.\.venv\Scripts\python.exe train.py --demo --output runs/retrained_demo

# Nghiên cứu dữ liệu mở UCI
.\.venv\Scripts\python.exe public_research\build_public_data.py
.\.venv\Scripts\python.exe public_research\train_public.py --out public_research/results/retrained
```

Kết quả UCI/mô phỏng mới được ghi vào thư mục kết quả riêng, không tự ghi đè snapshot đang hiển thị hoặc mô hình tư vấn chính.

### 8.4. Phân biệt kết quả nghiên cứu và khuyến nghị chính

- Khi có sở thích, điểm khuyến nghị tham khảo = 50% học lực + 30% tương đồng DISC + 20% sở thích.
- Nếu chưa có sở thích: 60% học lực + 40% DISC.
- Trọng số ngành do quản trị viên cấu hình hoặc lấy từ bộ tham chiếu, cần tiếp tục kiểm định bằng dữ liệu HUBT.
- Các nghiên cứu UCI/VNU không có đầy đủ cùng bộ đầu vào THPT, DISC và nhãn phù hợp từng ngành HUBT; không diễn giải kết quả của chúng thành độ chính xác tư vấn HUBT.
- Mô hình ML được huấn luyện ngoại tuyến; không tự huấn luyện lại theo từng thí sinh.
- Chatbot sử dụng LLM bên ngoài để diễn đạt và truy xuất thông tin; không phải mô hình ngôn ngữ tự huấn luyện của nhóm.

Nguồn tham chiếu:

- [Dữ liệu VNU](https://data.mendeley.com/datasets/23ppcdbmhc/1) · [Bài báo nghiên cứu](https://doi.org/10.1016/j.dib.2025.111438)
- [UCI – Predict Students' Dropout and Academic Success](https://archive.ics.uci.edu/dataset/697/predict+students+dropout+and+academic+success)
- [UCI – Student Performance](https://archive.ics.uci.edu/dataset/320/student+performance)

Xem thông tin giấy phép và phạm vi sử dụng trong `ml/**/SOURCES.md`. Chỉ phân phối dữ liệu đáp ứng điều kiện giấy phép và quyền riêng tư.

## 9. Kiểm tra sau khi cài đặt

- Backend hoạt động ở cổng 8080, kết nối đúng PostgreSQL.
- Frontend build được và hoạt động ở cổng 5173.
- Thực hiện đăng ký/đăng nhập hoặc dùng tài khoản kiểm thử được cấp quyền.
- Kiểm tra hồ sơ, điểm THPT, DISC, sở thích.
- Kiểm tra danh mục ngành, trọng số ngành, tạo lại gợi ý.
- Kiểm tra tab nghiên cứu UCI/VNU và chạy dự báo.
- Kiểm tra AI hội thoại, OTP và upload ảnh khi đã cấu hình dịch vụ tương ứng.
- Kiểm tra chức năng quản trị bằng tài khoản có quyền Admin.

Nếu lỗi 401/403, kiểm tra phiên đăng nhập, JWT và quyền người dùng. Nếu backend báo lỗi datasource/schema, kiểm tra JDBC URL, tài khoản, backup và phiên bản schema. Nếu chatbot hiện chế độ dữ liệu trực tiếp, kiểm tra API key, cấu hình OpenRouter, mạng và hạn mức. Không đưa key hoặc mật khẩu vào ảnh chụp log.

## 10. Quy trình Git và bảo mật

- Làm việc trên nhánh tính năng hoặc cập nhật; đưa thay đổi lên GitHub qua Pull Request.
- Không commit `application.properties` chứa bí mật, `.env`, database backup, ảnh cá nhân, `.venv`, `node_modules`, `target`, `dist` và thư mục backup.
- Rà soát `git status`, `git diff --cached --stat` và nội dung file trước khi commit/push.
- Không chia sẻ JWT secret, API key, Gmail App Password và mật khẩu DB.
- Nếu key/mật khẩu đã lọt vào lịch sử Git, thu hồi hoặc thay đổi khóa và xử lý lịch sử bị lộ; chỉ xóa file ở commit tiếp theo là chưa đủ.
- Không dùng `git push --force` để cập nhật nhánh chung.
- Kết quả ML công khai chỉ là kết quả thực nghiệm tham chiếu, không thay thế kiểm định trên dữ liệu thực tế HUBT.

---

HUBT Assistant — Đề tài nghiên cứu ứng dụng AI kết hợp DISC trong hỗ trợ tư vấn tuyển sinh và định hướng ngành học.
