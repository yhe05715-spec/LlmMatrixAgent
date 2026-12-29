package io.llmmatrix.platform;

import io.llmmatrix.platform.api.*;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.ErrorResponse;
import org.springframework.http.converter.HttpMessageNotReadableException;
import java.util.Map;

@RestControllerAdvice
class Errors {
    private static final Logger LOG = LoggerFactory.getLogger(Errors.class);
    static Object body(String path, String code, String msg) {
        if (path.equals("/v1/chat/completions")) return Map.of("error", Map.of(
                "type","platform_error","code",code,"message",msg));
        return Map.of("requestId",RequestContext.requestId(),"code",code,"message",msg);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handle(Exception ex, HttpServletRequest req) {
        int status = 503;
        String code = "UNAVAILABLE", msg = "服务暂不可用";
        if (ex instanceof ApiException a) {
            status = a.status(); code = a.code(); msg = a.getMessage();
        } else if (ex instanceof MaxUploadSizeExceededException) {
            status = 413; code = "TOO_LARGE"; msg = "文件超过限制";
        } else if (ex instanceof HttpMessageNotReadableException || ex instanceof ErrorResponse ||
                   ex instanceof IllegalArgumentException) {
            status = ex instanceof ErrorResponse e ? e.getStatusCode().value() : 400;
            code = switch (status) { case 404 -> "NOT_FOUND"; case 415 -> "UNSUPPORTED_MEDIA"; default -> "INVALID_REQUEST"; };
            msg = "请求格式或参数错误";
        }
        if (status >= 500) LOG.warn("request={} failure={} category={}",RequestContext.requestId(),code,ex.getClass().getSimpleName());
        var response = ResponseEntity.status(status);
        if (status == 429) response.header("Retry-After","5");
        return response.body(body(req.getRequestURI(),code,msg));
    }
}
