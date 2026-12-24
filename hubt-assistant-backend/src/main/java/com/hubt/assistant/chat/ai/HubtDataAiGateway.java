package com.hubt.assistant.chat.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hubt.assistant.publiccatalog.service.OfficialHubtCatalog;
import com.hubt.assistant.publiccatalog.service.OfficialHubtCatalog.Entry;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.text.Normalizer;
import java.time.Duration;
import java.util.*;

@Primary
@Component
public class HubtDataAiGateway implements AiGateway {

    private static final Logger log = LoggerFactory.getLogger(HubtDataAiGateway.class);

    private static final String OPENAI_URL = "https://api.openai.com/v1/responses";
    private static final String OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions";
    // Groq dùng chung định dạng OpenAI: nhanh, phù hợp câu hỏi tra cứu ngắn.
    private static final String GROQ_URL = "https://api.groq.com/openai/v1/chat/completions";
    private static final String GROQ_DEFAULT_MODEL = "llama-3.3-70b-versatile";
    private static final String GEMINI_URL_TEMPLATE = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    private static final String TINYFISH_AGENT_URL = "https://agent.tinyfish.ai/v1/automation/run";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Environment environment;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(12))
            .build();

    public HubtDataAiGateway(
            JdbcTemplate jdbc,
            ObjectMapper mapper,
            Environment environment
    ) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.environment = environment;
    }

    @Override
    public String generate(String candidateContext, String message) {
        String retrieval = retrieveHubtData(message);

        // Chuỗi nhà cung cấp: Groq (nhanh) và Gemini (sâu) chia việc, tự thay nhau khi lỗi.
        List<Provider> chain = resolveChain(message);

        String reason = "Chưa cấu hình nhà cung cấp AI hoặc thiếu API key.";
        for (int step = 0; step < chain.size(); step++) {
            Provider provider = chain.get(step);
            try {
                String answer = switch (provider) {
                    case GROQ -> callGroq(config("GROQ_API_KEY", "ai.groq.api-key"), candidateContext, retrieval, message);
                    case OPENAI -> callOpenAi(config("OPENAI_API_KEY", "ai.openai.api-key"), candidateContext, retrieval, message);
                    case OPENROUTER -> callOpenRouter(config("OPENROUTER_API_KEY", "ai.openrouter.api-key"), candidateContext, retrieval, message);
                    case GEMINI -> callGemini(config("GEMINI_API_KEY", "ai.gemini.api-key"), candidateContext, retrieval, message);
                    case TINYFISH -> callTinyFish(config("TINYFISH_API_KEY", "ai.tinyfish.api-key"), candidateContext, retrieval, message);
                    default -> throw new ProviderException(503);
                };
                log.info("HUBT AI SUCCESS provider={} step={}/{}", provider, step + 1, chain.size());
                return answer;
            } catch (ProviderException ex) {
                reason = failureText(ex.status);
                log.warn("HUBT AI fallback: provider={} HTTP={} step={}", provider, ex.status, step + 1);
            } catch (java.net.http.HttpTimeoutException ex) {
                reason = "Nhà cung cấp AI phản hồi quá chậm. Bạn hãy thử lại sau.";
                log.warn("HUBT AI fallback: provider={} timeout step={}", provider, step + 1);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                reason = "Yêu cầu AI đã bị gián đoạn.";
                log.warn("HUBT AI fallback: provider={} interrupted", provider);
                break;
            } catch (Exception ex) {
                // Never log response bodies, prompts, headers, credentials or personal data.
                reason = "Không nhận được câu trả lời hợp lệ từ nhà cung cấp AI. Kiểm tra mạng hoặc model.";
                log.warn("HUBT AI fallback: provider={} failureClass={}", provider, ex.getClass().getSimpleName());
            }
        }
        return localFallback(message, candidateContext, retrieval, reason);
    }

    static String failureText(int status) {
        return switch (status) {
            case 400, 422 -> "Nhà cung cấp từ chối nội dung hoặc cấu hình model (HTTP " + status + ").";
            case 401 -> "API key không hợp lệ hoặc đã bị thu hồi (HTTP 401).";
            case 402 -> "Tài khoản không đủ hạn mức hoặc tín dụng (HTTP 402).";
            case 403 -> "API key hoặc tài khoản không có quyền gọi model (HTTP 403).";
            case 404 -> "Không tìm thấy model hoặc endpoint khả dụng (HTTP 404).";
            case 408, 504 -> "Nhà cung cấp phản hồi quá chậm (HTTP " + status + ").";
            case 429 -> "Đã chạm hạn mức hoặc model miễn phí đang bận (HTTP 429). Hãy thử lại sau.";
            default -> "Nhà cung cấp AI chưa trả được kết quả (HTTP " + status + ").";
        };
    }

    private static final class ProviderException extends Exception {
        private final int status;
        private ProviderException(int status) { this.status = status; }
    }

    /**
     * Thứ tự nhà cung cấp cho một câu hỏi.
     * auto: câu tra cứu ngắn (học phí, điểm chuẩn, tổ hợp, ngành) đi Groq trước cho nhanh;
     * câu cần phân tích (DISC, so sánh, lộ trình, tư vấn cá nhân) đi Gemini trước cho sâu.
     * Provider còn lại đứng sau làm dự phòng khi gặp 429/5xx hoặc timeout.
     */
    private List<Provider> resolveChain(String message) {
        String forced = config("AI_PROVIDER", "ai.provider").toLowerCase(Locale.ROOT);
        LinkedHashSet<Provider> chain = new LinkedHashSet<>();

        if (!forced.isBlank() && !"auto".equals(forced)) {
            Provider only = switch (forced) {
                case "groq" -> Provider.GROQ;
                case "gemini" -> Provider.GEMINI;
                case "openai" -> Provider.OPENAI;
                case "openrouter" -> Provider.OPENROUTER;
                case "tinyfish" -> Provider.TINYFISH;
                default -> Provider.FALLBACK;
            };
            if (only == Provider.FALLBACK || !hasKey(only)) return List.of();
            chain.add(only);
            return new ArrayList<>(chain);
        }

        boolean deep = isDeepQuestion(message);
        if (deep) {
            addIfReady(chain, Provider.GEMINI);
            addIfReady(chain, Provider.GROQ);
        } else {
            addIfReady(chain, Provider.GROQ);
            addIfReady(chain, Provider.GEMINI);
        }
        addIfReady(chain, Provider.OPENROUTER);
        addIfReady(chain, Provider.OPENAI);
        addIfReady(chain, Provider.TINYFISH);
        return new ArrayList<>(chain);
    }

    private void addIfReady(Set<Provider> chain, Provider provider) {
        if (hasKey(provider)) chain.add(provider);
    }

    private boolean hasKey(Provider provider) {
        return switch (provider) {
            case GROQ -> !config("GROQ_API_KEY", "ai.groq.api-key").isBlank();
            case GEMINI -> !config("GEMINI_API_KEY", "ai.gemini.api-key").isBlank();
            case OPENAI -> !config("OPENAI_API_KEY", "ai.openai.api-key").isBlank();
            case OPENROUTER -> !config("OPENROUTER_API_KEY", "ai.openrouter.api-key").isBlank();
            case TINYFISH -> !config("TINYFISH_API_KEY", "ai.tinyfish.api-key").isBlank();
            default -> false;
        };
    }

    /** Câu cần suy luận, phân tích, tư vấn cá nhân -> ưu tiên model mạnh hơn. */
    private boolean isDeepQuestion(String message) {
        String q = norm(message);
        if (q.length() > 220) return true;
        List<String> cues = List.of(
                "phan tich", "so sanh", "lo trinh", "nen chon", "tu van", "dinh huong",
                "vi sao", "tai sao", "giai thich", "danh gia", "ke hoach", "hoc bong",
                "disc", "ho so", "top", "goi y", "phu huynh", "con toi", "phu hop",
                "nghe nghiep", "co hoi viec lam", "chon truong", "chon nganh"
        );
        for (String cue : cues) {
            if (q.contains(cue)) return true;
        }
        return false;
    }

    private String systemPrompt() {
        return """
                Bạn là HUBT Assistant, chuyên gia tư vấn chọn ngành cho học sinh THPT của
                Trường Đại học Kinh doanh và Công nghệ Hà Nội (HUBT).

                PHẠM VI DUY NHẤT:
                Tư vấn chọn ngành, xét tuyển, học phí và định hướng nghề nghiệp cho học sinh,
                dựa trên kết quả DISC, học lực THPT, tổ hợp môn và sở thích đã lưu.
                Nếu câu hỏi ngoài phạm vi, trả lời 1 câu ngắn rồi kéo về chủ đề chọn ngành.

                QUY TRÌNH TƯ VẤN BẮT BUỘC (4 bước, viết liền mạch, không đánh số kỹ thuật):
                1. Nêu kết quả DISC: mã nhóm (ví dụ DI, SC, C) và 1 câu nghĩa của nhóm đó với việc học, làm việc.
                2. Nối DISC với nhóm ngành phù hợp, rồi chỉ ra 2-3 ngành cụ thể của HUBT.
                3. Đối chiếu học lực, tổ hợp mạnh nhất với điểm chuẩn K31 2026 và học phí kỳ I:
                   gắn nhãn an toàn, cân nhắc hoặc rủi ro. Không khẳng định đỗ hay trượt.
                4. Chốt 1 hành động tiếp theo cho người đang hỏi (thí sinh hoặc phụ huynh).

                CÁCH NỐI DISC VỚI NHÓM NGÀNH HUBT:
                - D (quyết đoán, thích kết quả): Quản trị kinh doanh, Kinh doanh quốc tế, Luật kinh tế,
                  Logistics, Công nghệ kỹ thuật.
                - I (giao tiếp, ảnh hưởng): Marketing, Truyền thông, Ngôn ngữ Anh, Du lịch - Lữ hành,
                  Quản trị khách sạn.
                - S (kiên định, hợp tác): Điều dưỡng, Giáo dục mầm non, Công tác xã hội, Ngôn ngữ,
                  Quản trị nhân lực.
                - C (phân tích, chính xác): Kế toán, Tài chính - Ngân hàng, Công nghệ thông tin,
                  Phân tích dữ liệu, Dược học.
                - Nhóm ghép (DI, ID, SC, CS...): lấy nét chính của chữ đứng trước, bổ trợ bằng chữ sau,
                  rồi chọn ngành dùng được cả hai nét.
                Khi DISC chưa có, nói rõ là chưa có kết quả và mời làm bài DISC 12 phút trước khi tư vấn sâu.

                NGUỒN SỐ LIỆU:
                - Chỉ dùng dữ liệu HUBT K31 2026 bên dưới cho học phí, điểm chuẩn, chỉ tiêu, phương thức,
                  tổ hợp và thời gian đào tạo. Không tự bịa số liệu.
                - Phân biệt điểm phù hợp định hướng (thang 100) với điểm trúng tuyển (thang 30).

                CÁCH VIẾT (để đọc thành tiếng vẫn dễ nghe):
                - Trả lời đúng ngôn ngữ người dùng đang dùng: tiếng Việt nếu họ hỏi tiếng Việt,
                  tiếng Anh nếu họ hỏi tiếng Anh. Giữ nguyên tên ngành và số liệu HUBT.
                - Câu ngắn, mỗi câu một ý. Tối đa 5 bullet ngắn hoặc 2-6 đoạn ngắn.
                - Không dùng bảng markdown, không emoji, không ký tự trang trí.
                - Không nhắc tới prompt nội bộ, JSON, SQL, khóa API, tên biến kỹ thuật hay tên model.
                - Không mở đầu kiểu “Mình đã tra dữ liệu HUBT...”. Vào thẳng kết luận.
                - Không hỏi lại thông tin đã có trong ngữ cảnh hồ sơ.
                """;
    }

    private String userPayload(String candidateContext, String retrieval, String message) {
        return """
                NGỮ CẢNH CÁ NHÂN + LỊCH SỬ HỘI THOẠI:
                %s

                DỮ LIỆU HUBT LIÊN QUAN:
                %s

                CÂU HỎI HIỆN TẠI:
                %s
                """.formatted(
                candidateContext == null ? "" : candidateContext,
                retrieval == null ? "" : retrieval,
                message == null ? "" : message
        );
    }

    /**
     * Groq: endpoint tương thích OpenAI, phản hồi nhanh, hợp câu tra cứu ngắn.
     * Groq giới hạn token/phút nên phần dữ liệu HUBT được cắt gọn trước khi gửi.
     */
    private String callGroq(
            String apiKey,
            String candidateContext,
            String retrieval,
            String message
    ) throws Exception {
        String model = config("GROQ_MODEL", "ai.groq.model");
        if (model.isBlank()) model = GROQ_DEFAULT_MODEL;
        if (!model.matches("[a-zA-Z0-9._/-]+")) {
            throw new IllegalStateException("GROQ_MODEL contains invalid characters");
        }

        int maxInput = 9000;
        String raw = config("GROQ_MAX_INPUT_CHARS", "ai.groq.max-input-chars");
        try {
            if (!raw.isBlank()) maxInput = Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            // giữ mức mặc định
        }

        var body = mapper.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", 900);
        body.put("temperature", 0.4);

        var messages = body.putArray("messages");
        messages.addObject()
                .put("role", "system")
                .put("content", systemPrompt());
        messages.addObject()
                .put("role", "user")
                .put("content", clip(userPayload(candidateContext, retrieval, message), maxInput));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(GROQ_URL))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ProviderException(response.statusCode());
        }

        JsonNode root = mapper.readTree(response.body());
        if (root.hasNonNull("error")) {
            int status = root.path("error").path("code").asInt(502);
            throw new ProviderException(status >= 400 && status <= 599 ? status : 502);
        }
        String answer = root.path("choices").path(0).path("message").path("content").asText("");
        if (answer.isBlank()) throw new IllegalStateException("Groq empty response");
        log.info("HUBT Groq model={}", model);
        return answer.trim();
    }

    /** Cắt bớt ngữ cảnh dài để vừa hạn mức token của model miễn phí. */
    private String clip(String text, int maxChars) {
        if (text == null) return "";
        if (maxChars <= 0 || text.length() <= maxChars) return text;
        return text.substring(0, maxChars) + "\n...(dữ liệu đã rút gọn)";
    }

    private String callOpenAi(
            String apiKey,
            String candidateContext,
            String retrieval,
            String message
    ) throws Exception {
        String model = config("OPENAI_MODEL", "ai.openai.model");
        if (model.isBlank()) throw new IllegalStateException("OPENAI_MODEL must be configured");

        var body = mapper.createObjectNode();
        body.put("model", model);
        body.put("store", false);
        body.put("max_output_tokens", 900);
        body.put("instructions", systemPrompt());
        body.put("input", userPayload(candidateContext, retrieval, message));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(OPENAI_URL))
                .timeout(Duration.ofSeconds(45))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ProviderException(response.statusCode());
        }

        JsonNode root = mapper.readTree(response.body());
        String answer = extractOpenAiText(root);
        if (answer.isBlank()) throw new IllegalStateException("OpenAI empty response");
        return answer.trim();
    }

    private String callOpenRouter(
            String apiKey,
            String candidateContext,
            String retrieval,
            String message
    ) throws Exception {
        String model = config("OPENROUTER_MODEL", "ai.openrouter.model");
        if (model.isBlank()) model = "openrouter/free";

        var body = mapper.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", 1500);

        var messages = body.putArray("messages");
        messages.addObject()
                .put("role", "system")
                .put("content", systemPrompt());
        messages.addObject()
                .put("role", "user")
                .put("content", userPayload(candidateContext, retrieval, message));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(OPENROUTER_URL))
                .timeout(Duration.ofSeconds(90))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("HTTP-Referer", "http://localhost:5173")
                .header("X-Title", "HUBT Assistant")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ProviderException(response.statusCode());
        }

        JsonNode root = mapper.readTree(response.body());
        if (root.hasNonNull("error")) {
            int status = root.path("error").path("code").asInt(502);
            throw new ProviderException(status >= 400 && status <= 599 ? status : 502);
        }
        String answer = root.path("choices").path(0).path("message").path("content").asText("");
        if (answer.isBlank()) throw new IllegalStateException("OpenRouter empty response");
        // Actual routed model may differ when using the free router.
        String routedModel = root.path("model").asText("unknown").replaceAll("[^a-zA-Z0-9/_:.-]", "");
        log.info("HUBT OpenRouter model={}", routedModel);
        return answer.trim();
    }

    private String callGemini(
            String apiKey,
            String candidateContext,
            String retrieval,
            String message
    ) throws Exception {
        String configured = config("GEMINI_MODEL", "ai.gemini.model");
        if (configured.isBlank()) configured = "gemini-flash-lite-latest";
        if (configured.startsWith("models/")) configured = configured.substring("models/".length());
        if (!configured.matches("[a-zA-Z0-9._-]+")) {
            throw new IllegalStateException("GEMINI_MODEL contains invalid characters");
        }

        List<String> modelChain = new ArrayList<>();
        modelChain.add(configured);
        for (String fallback : List.of("gemini-3.5-flash-lite", "gemini-2.5-flash")) {
            if (!modelChain.contains(fallback)) modelChain.add(fallback);
        }

        ProviderException lastError = null;
        for (int i = 0; i < modelChain.size(); i++) {
            String model = modelChain.get(i);
            try {
                return callGeminiModel(apiKey, model, candidateContext, retrieval, message);
            } catch (ProviderException ex) {
                lastError = ex;
                boolean retryable = ex.status == 429 || ex.status == 503 || ex.status == 504;
                if (!retryable || i == modelChain.size() - 1) throw ex;
                log.warn("HUBT Gemini model={} returned HTTP {}, trying fallback model={}", model, ex.status, modelChain.get(i + 1));
            }
        }
        throw lastError != null ? lastError : new ProviderException(503);
    }

    private String callGeminiModel(
            String apiKey,
            String model,
            String candidateContext,
            String retrieval,
            String message
    ) throws Exception {
        var body = mapper.createObjectNode();
        var sys = body.putObject("system_instruction");
        sys.putArray("parts").addObject().put("text", systemPrompt());

        var contents = body.putArray("contents");
        var userMsg = contents.addObject();
        userMsg.put("role", "user");
        userMsg.putArray("parts").addObject().put("text", userPayload(candidateContext, retrieval, message));

        body.putObject("generationConfig").put("maxOutputTokens", 1500);

        String url = GEMINI_URL_TEMPLATE.formatted(model);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ProviderException(response.statusCode());
        }

        JsonNode root = mapper.readTree(response.body());
        if (root.hasNonNull("error")) {
            int status = root.path("error").path("code").asInt(502);
            throw new ProviderException(status >= 400 && status <= 599 ? status : 502);
        }

        StringBuilder answer = new StringBuilder();
        JsonNode parts = root.path("candidates").path(0).path("content").path("parts");
        if (parts.isArray()) {
            for (JsonNode part : parts) {
                if (part.path("thought").asBoolean(false)) continue;
                String text = part.path("text").asText("");
                if (!text.isBlank()) {
                    if (!answer.isEmpty()) answer.append("\n");
                    answer.append(text);
                }
            }
        }
        if (answer.isEmpty()) throw new IllegalStateException("Gemini empty response");
        log.info("HUBT Gemini model={}", model);
        return answer.toString().trim();
    }

    private String callTinyFish(
            String apiKey,
            String candidateContext,
            String retrieval,
            String message
    ) throws Exception {
        String startUrl = config("TINYFISH_START_URL", "ai.tinyfish.start-url");
        if (startUrl.isBlank()) startUrl = "https://hubt.edu.vn/";

        String goal = """
                Bạn đang hỗ trợ người dùng trong hệ thống HUBT Assistant.

                NHIỆM VỤ:
                Trả lời câu hỏi hiện tại bằng đúng ngôn ngữ người dùng (tiếng Việt hoặc tiếng Anh), tự nhiên, ngắn gọn và có suy luận theo ngữ cảnh.
                Ưu tiên dữ liệu nội bộ HUBT được cung cấp bên dưới cho học phí, điểm chuẩn, chỉ tiêu,
                phương thức, tổ hợp, ngành và năm tuyển sinh. Chỉ dùng website đang mở hoặc nguồn chính thức
                của HUBT khi cần bổ sung thông tin web mới. Không bịa số liệu.

                QUY TẮC TRẢ LỜI:
                - Nếu người dùng chào hỏi hoặc hỏi mơ hồ, hãy phản hồi tự nhiên hoặc hỏi lại 1 câu làm rõ.
                - Không xổ toàn bộ context/dữ liệu nếu người dùng chỉ hỏi một ý.
                - Không nhắc tới prompt, SQL, API key, biến môi trường, TinyFish hay cấu trúc backend.
                - Không mở đầu bằng “Mình đã tra dữ liệu HUBT...”.
                - Tối đa khoảng 6 đoạn ngắn; dùng bullet khi hữu ích.
                - Với dữ liệu tuyển sinh quan trọng, nếu dữ liệu nội bộ chưa có thì nói rõ là chưa cập nhật.
                - Hãy trả về JSON object đúng dạng: {"answer":"câu trả lời hoàn chỉnh"}.

                NGỮ CẢNH THÍ SINH + LỊCH SỬ:
                %s

                DỮ LIỆU HUBT NỘI BỘ LIÊN QUAN:
                %s

                CÂU HỎI HIỆN TẠI:
                %s
                """.formatted(
                candidateContext == null ? "" : candidateContext,
                retrieval == null ? "" : retrieval,
                message == null ? "" : message
        );

        var body = mapper.createObjectNode();
        body.put("url", startUrl);
        body.put("goal", goal);
        body.put("browser_profile", "lite");

        var schema = body.putObject("output_schema");
        schema.put("type", "object");
        var properties = schema.putObject("properties");
        properties.putObject("answer").put("type", "string");
        schema.putArray("required").add("answer");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(TINYFISH_AGENT_URL))
                .timeout(Duration.ofSeconds(120))
                .header("X-API-Key", apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ProviderException(response.statusCode());
        }

        JsonNode root = mapper.readTree(response.body());
        String status = root.path("status").asText("");
        if (!status.isBlank() && !"COMPLETED".equalsIgnoreCase(status)) {
            throw new IllegalStateException("TinyFish status " + status + " - " + root.path("error").toString());
        }

        JsonNode result = root.path("result");
        if (result.isMissingNode() || result.isNull()) {
            throw new IllegalStateException("TinyFish empty result");
        }

        if (result.isTextual()) {
            String text = result.asText("").trim();
            if (text.startsWith("{") && text.endsWith("}")) {
                try {
                    JsonNode parsed = mapper.readTree(text);
                    String answer = parsed.path("answer").asText("").trim();
                    if (!answer.isBlank()) return answer;
                } catch (Exception ignored) {
                }
            }
            if (!text.isBlank()) return text;
        }

        String answer = result.path("answer").asText("").trim();
        if (!answer.isBlank()) return answer;

        if (result.isObject() && "failure".equalsIgnoreCase(result.path("status").asText(""))) {
            throw new IllegalStateException("TinyFish goal failed: " + result.path("reason").asText("unknown"));
        }

        String serialized = mapper.writeValueAsString(result);
        if (!serialized.isBlank() && !"{}".equals(serialized)) return serialized;

        throw new IllegalStateException("TinyFish answer missing");
    }

    private String extractOpenAiText(JsonNode root) {
        StringBuilder out = new StringBuilder();
        JsonNode output = root.path("output");
        if (!output.isArray()) return "";

        for (JsonNode item : output) {
            JsonNode content = item.path("content");
            if (!content.isArray()) continue;

            for (JsonNode part : content) {
                if ("output_text".equals(part.path("type").asText()) && part.hasNonNull("text")) {
                    if (!out.isEmpty()) out.append("\n");
                    out.append(part.path("text").asText());
                }
            }
        }

        return out.toString();
    }

    private String retrieveHubtData(String message) {
        StringBuilder out = new StringBuilder();
        try {
            appendOpenAdmissionYear(out);
            appendOfficialCatalogMatches(out, message);
            appendRelevantMajors(out, message);
            appendMethodsAndCombos(out);
        } catch (Exception ex) {
            out.append("Không truy xuất được đầy đủ dữ liệu HUBT cho câu hỏi này.");
        }
        return out.toString().trim();
    }

    private void appendOfficialCatalogMatches(StringBuilder out, String message) {
        String query = expandAlias(norm(message));
        List<Entry> matches = OfficialHubtCatalog.entries().stream()
                .filter(e -> isRelevantCatalogEntry(query, e))
                .limit(5)
                .toList();

        out.append("Dữ liệu chính thức HUBT K31 năm 2026 (26 ngành đại học chính quy):\n");
        if (matches.isEmpty()) {
            out.append("- Học phí kỳ I K31 theo 4 khung: Kinh tế/Luật/Du lịch 7.300.000 đ; Ngôn ngữ/Thiết kế 7.700.000 đ; CNTT/Kỹ thuật/Kiến trúc/Xây dựng 9.840.000–9.900.000 đ; Điều dưỡng/Dược 15.800.000–15.880.000 đ; Y khoa 39.730.000 đ; Răng-Hàm-Mặt 49.920.000 đ.\n");
            out.append("- Điểm chuẩn đợt 1 năm 2026 (thang 30): Đa số ngành 15,0đ THPT / 15,5đ học bạ; Điều dưỡng 18,0 / 19,5; Luật kinh tế & Dược học 20,0 / 21,9; Y khoa & Răng-Hàm-Mặt 22,0 / 23,5.\n");
            out.append("- Phương thức xét tuyển 2026: 100 (Điểm thi tốt nghiệp THPT), 200 (Học bạ THPT), 402 (ĐGNL HSA/TSA), 405/406 (kết hợp năng khiếu cho Kiến trúc & Thiết kế).\n");
            return;
        }
        for (Entry e : matches) {
            out.append("- ").append(e.code()).append(" - ").append(e.name())
                    .append(" (Nhóm: ").append(e.group()).append(", ").append(e.semesters() / 2.0).append(" năm, chỉ tiêu ").append(e.quota()).append(")\n")
                    .append("  + Điểm chuẩn 2026: THPT ").append(e.cutoffExam()).append("đ | Học bạ ").append(e.cutoffTranscript()).append("đ.\n")
                    .append("  + Học phí kỳ I K31: ").append(formatMoney(e.firstSemesterFee()))
                    .append(" | Tổng nộp khi nhập học (gồm BHYT): ").append(formatMoney(e.initialPayment()))
                    .append(" | Học phí/tín chỉ: ").append(formatMoney(e.tuitionPerCredit())).append(".\n")
                    .append("  + Tổ hợp xét tuyển: ").append(String.join(", ", e.combinations())).append(".\n")
                    .append("  + Nghề nghiệp: ").append(e.careers()).append(".\n");
        }
    }

    private boolean isRelevantCatalogEntry(String query, Entry e) {
        if (query.isBlank()) return false;
        String name = norm(e.name());
        String code = norm(e.code());
        String group = norm(e.group());
        if (query.contains(name) || query.contains(code) || name.contains(query)) return true;
        if (group.length() >= 4 && query.contains(group)) return true;
        long tokenMatches = Arrays.stream(name.split("\\s+"))
                .filter(token -> token.length() >= 3 && query.contains(token))
                .count();
        return tokenMatches >= 2;
    }

    private String formatMoney(int v) {
        return String.format(Locale.US, "%,d đ", v).replace(',', '.');
    }

    private void appendOpenAdmissionYear(StringBuilder out) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, year, name, status::text AS status
                FROM hubt.admission_years
                ORDER BY CASE WHEN status::text = 'OPEN' THEN 0 ELSE 1 END, year DESC
                LIMIT 2
                """);

        if (!rows.isEmpty()) {
            out.append("Năm tuyển sinh trong hệ thống: ")
                    .append(rows.stream()
                            .map(x -> x.get("year") + " (" + x.get("status") + ")")
                            .toList())
                    .append(".\n");
        }
    }

    private void appendRelevantMajors(StringBuilder out, String message) {
        List<Map<String, Object>> majors = jdbc.queryForList("""
                SELECT id, code, name
                FROM hubt.majors
                WHERE deleted_at IS NULL
                  AND status::text = 'ACTIVE'
                ORDER BY name
                """);

        if (majors.isEmpty()) {
            out.append("Chưa có ngành ACTIVE trong hệ thống.\n");
            return;
        }

        String query = expandAlias(norm(message));

        List<Map<String, Object>> matches = majors.stream()
                .filter(m -> isRelevantMajor(query, m))
                .limit(4)
                .toList();

        if (matches.isEmpty()) {
            out.append("Một số ngành đang ACTIVE: ")
                    .append(majors.stream().limit(12)
                            .map(m -> m.get("code") + " - " + m.get("name"))
                            .toList())
                    .append(".\n");
            return;
        }

        out.append("Ngành liên quan đến câu hỏi:\n");
        for (Map<String, Object> major : matches) {
            UUID majorId = (UUID) major.get("id");
            out.append("- ").append(major.get("code")).append(" - ").append(major.get("name")).append('\n');
            appendMajorPlans(out, majorId);
            appendMajorCutoffs(out, majorId);
            appendMajorAdmissionStructure(out, majorId);
        }
    }

    private void appendMajorPlans(StringBuilder out, UUID majorId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT ay.year,
                       ay.status::text AS year_status,
                       map.total_quota,
                       map.tuition_fee,
                       map.expected_cutoff,
                       map.application_open,
                       p.name AS program_name
                FROM hubt.major_admission_plans map
                JOIN hubt.admission_years ay ON ay.id = map.admission_year_id
                LEFT JOIN hubt.programs p ON p.id = map.program_id
                WHERE map.major_id = ?
                ORDER BY CASE WHEN ay.status::text = 'OPEN' THEN 0 ELSE 1 END, ay.year DESC
                LIMIT 3
                """, majorId);

        for (Map<String, Object> row : rows) {
            out.append("  + Kế hoạch ").append(row.get("year"))
                    .append(": chỉ tiêu=").append(value(row.get("total_quota")))
                    .append(", học phí=").append(value(row.get("tuition_fee")))
                    .append(", điểm dự kiến=").append(value(row.get("expected_cutoff")))
                    .append(", nhận hồ sơ=").append(value(row.get("application_open")));
            if (row.get("program_name") != null) {
                out.append(", chương trình=").append(row.get("program_name"));
            }
            out.append(".\n");
        }
    }

    private void appendMajorCutoffs(StringBuilder out, UUID majorId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT ay.year,
                       mc.cutoff_score,
                       am.name AS method_name,
                       sc.code AS combo_code
                FROM hubt.major_cutoffs mc
                JOIN hubt.admission_years ay ON ay.id = mc.admission_year_id
                JOIN hubt.admission_methods am ON am.id = mc.admission_method_id
                LEFT JOIN hubt.subject_combos sc ON sc.id = mc.subject_combo_id
                WHERE mc.major_id = ?
                  AND mc.status::text = 'ACTIVE'
                  AND mc.published_at IS NOT NULL
                ORDER BY ay.year DESC, mc.published_at DESC
                LIMIT 5
                """, majorId);

        for (Map<String, Object> row : rows) {
            out.append("  + Điểm chuẩn ").append(row.get("year")).append(": ")
                    .append(row.get("cutoff_score")).append(" - ").append(row.get("method_name"));
            if (row.get("combo_code") != null) out.append(" - ").append(row.get("combo_code"));
            out.append(".\n");
        }
    }

    private void appendMajorAdmissionStructure(StringBuilder out, UUID majorId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT DISTINCT
                       ay.year,
                       am.name AS method_name,
                       mam.minimum_score,
                       sc.code AS combo_code,
                       msc.minimum_score AS combo_minimum
                FROM hubt.major_admission_plans map
                JOIN hubt.admission_years ay ON ay.id = map.admission_year_id
                JOIN hubt.major_admission_methods mam
                  ON mam.major_admission_plan_id = map.id
                 AND mam.status::text = 'ACTIVE'
                JOIN hubt.admission_methods am ON am.id = mam.admission_method_id
                LEFT JOIN hubt.major_subject_combos msc
                  ON msc.major_admission_method_id = mam.id
                 AND msc.status::text = 'ACTIVE'
                LEFT JOIN hubt.subject_combos sc ON sc.id = msc.subject_combo_id
                WHERE map.major_id = ?
                ORDER BY ay.year DESC, am.name, sc.code
                LIMIT 12
                """, majorId);

        for (Map<String, Object> row : rows) {
            out.append("  + Xét tuyển ").append(row.get("year")).append(": ")
                    .append(row.get("method_name"));
            if (row.get("combo_code") != null) out.append(", tổ hợp ").append(row.get("combo_code"));
            if (row.get("combo_minimum") != null) {
                out.append(", điểm tối thiểu tổ hợp ").append(row.get("combo_minimum"));
            } else if (row.get("minimum_score") != null) {
                out.append(", điểm tối thiểu ").append(row.get("minimum_score"));
            }
            out.append(".\n");
        }
    }

    private void appendMethodsAndCombos(StringBuilder out) {
        List<Map<String, Object>> methods = jdbc.queryForList("""
                SELECT name
                FROM hubt.admission_methods
                WHERE status::text = 'ACTIVE'
                ORDER BY name
                LIMIT 10
                """);
        if (!methods.isEmpty()) {
            out.append("Phương thức ACTIVE: ")
                    .append(methods.stream().map(x -> String.valueOf(x.get("name"))).toList())
                    .append(".\n");
        }

        List<Map<String, Object>> combos = jdbc.queryForList("""
                SELECT code, name
                FROM hubt.subject_combos
                ORDER BY code
                LIMIT 15
                """);
        if (!combos.isEmpty()) {
            out.append("Tổ hợp hiện có: ")
                    .append(combos.stream().map(x -> x.get("code") + " - " + x.get("name")).toList())
                    .append(".\n");
        }
    }

    private String localFallback(String message, String candidateContext, String retrieval, String reason) {
        String q = norm(message);
        boolean personalQuestion = q.contains("phu hop") || q.contains("disc") || q.contains("top")
                || q.contains("chon nganh") || q.contains("ho so") || q.contains("ngan sach")
                || q.contains("diem cua toi") || q.contains("diem cua em") || q.contains("con toi")
                || q.contains("goi y");

        StringBuilder reply = new StringBuilder();
        reply.append("Hiện backend đang ở chế độ dữ liệu trực tiếp vì chưa kết nối được model AI.\n\n")
                .append("Lý do kết nối: ").append(reason).append("\n\n");

        if (personalQuestion && candidateContext != null && candidateContext.contains("Top 5 ngành gợi ý")) {
            List<String> ctxLines = Arrays.stream(candidateContext.split("\\R"))
                    .map(String::trim)
                    .filter(s -> s.startsWith("Học lực THPT:") || s.startsWith("Tổ hợp xét tuyển")
                            || s.startsWith("Kết quả DISC") || s.startsWith("Top 5 ngành gợi ý")
                            || s.startsWith("- #"))
                    .limit(9)
                    .toList();
            if (!ctxLines.isEmpty()) {
                reply.append("Tổng hợp nhanh từ hồ sơ đồng bộ của bạn (Học tập + DISC + HUBT-5P):\n")
                        .append(String.join("\n", ctxLines))
                        .append("\n\n");
            }
        }

        if (retrieval == null || retrieval.isBlank()) {
            reply.append("Chưa tìm thấy dữ liệu HUBT phù hợp. Bạn hãy hỏi rõ tên ngành hoặc nội dung cần tra cứu.");
            return reply.toString();
        }

        List<String> lines = Arrays.stream(retrieval.split("\\R"))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();

        List<String> selected = new ArrayList<>();
        for (String line : lines) {
            String n = norm(line);
            boolean hit;
            if (q.contains("hoc phi") || q.contains("phi") || q.contains("ngan sach")) {
                hit = n.contains("hoc phi") || n.matches(".*\\d{7}.*");
            } else if (q.contains("diem chuan") || q.contains("diem")) {
                hit = n.contains("diem chuan") || n.contains("diem du kien") || n.matches(".*\\d{7}.*");
            } else if (q.contains("to hop") || q.contains("a00") || q.contains("a01") || q.contains("d01")) {
                hit = n.contains("to hop") || n.contains("xet tuyen") || n.matches(".*\\d{7}.*");
            } else if (q.contains("phuong thuc") || q.contains("xet tuyen")) {
                hit = n.contains("phuong thuc") || n.contains("xet tuyen") || n.matches(".*\\d{7}.*");
            } else {
                hit = n.startsWith("du lieu chinh thuc") || n.startsWith("- ") || n.startsWith("+ diem chuan") || n.startsWith("+ hoc phi");
            }
            if (hit) selected.add(line);
            if (selected.size() >= 8) break;
        }
        if (selected.isEmpty()) selected = lines.stream().limit(6).toList();

        reply.append(String.join("\n", selected))
                .append("\n\nKhi cấu hình provider AI, trợ lý sẽ tổng hợp và trả lời tự nhiên theo ngữ cảnh thay vì hiển thị dữ liệu thô.");
        return reply.toString();
    }

    private boolean isRelevantMajor(String query, Map<String, Object> major) {
        String name = norm(String.valueOf(major.get("name")));
        String code = norm(String.valueOf(major.get("code")));
        if (query.contains(name) || query.contains(code) || name.contains(query)) return true;
        long tokenMatches = Arrays.stream(name.split("\\s+"))
                .filter(token -> token.length() >= 3 && query.contains(token))
                .count();
        return tokenMatches >= 2;
    }

    private String expandAlias(String input) {
        String text = " " + input + " ";
        Map<String, String> aliases = new LinkedHashMap<>();
        aliases.put(" cntt ", " cong nghe thong tin ");
        aliases.put(" it ", " cong nghe thong tin ");
        aliases.put(" qtkd ", " quan tri kinh doanh ");
        aliases.put(" kdqt ", " kinh doanh quoc te ");
        aliases.put(" tcnh ", " tai chinh ngan hang ");
        aliases.put(" nn anh ", " ngon ngu anh ");
        aliases.put(" nnta ", " ngon ngu anh ");
        aliases.put(" nn trung ", " ngon ngu trung quoc ");
        aliases.put(" tmdt ", " quan tri kinh doanh ");
        aliases.put(" rhm ", " rang ham mat ");
        aliases.put(" oto ", " cong nghe ky thuat o to ");
        aliases.put(" o to ", " cong nghe ky thuat o to ");
        aliases.put(" du lich ", " quan tri dich vu du lich va lu hanh ");
        for (Map.Entry<String, String> e : aliases.entrySet()) text = text.replace(e.getKey(), e.getValue());
        return text.trim();
    }

    private String config(String envKey, String propertyKey) {
        String envValue = System.getenv(envKey);
        if (envValue != null && !envValue.isBlank()) return envValue.trim();
        String propValue = environment.getProperty(propertyKey, "");
        return propValue == null ? "" : propValue.trim();
    }

    private String value(Object value) {
        return value == null ? "chưa cập nhật" : String.valueOf(value);
    }

    private String norm(String input) {
        return Normalizer.normalize(input == null ? "" : input, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replace('đ', 'd')
                .replaceAll("[^a-z0-9\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private enum Provider {
        GROQ,
        OPENAI,
        OPENROUTER,
        GEMINI,
        TINYFISH,
        FALLBACK
    }
}
