package top.yms.storage.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import top.yms.storage.entity.BaseResponse;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<BaseResponse<Object>> onMaxUploadSizeExceeded(MaxUploadSizeExceededException e,
                                                                        HttpServletRequest request) {
        log.warn("upload size exceeded, path={}", request.getRequestURI(), e);
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(BaseResponse.failed(null));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<BaseResponse<Object>> onIllegalArgument(IllegalArgumentException e,
                                                                  HttpServletRequest request) {
        log.warn("bad request, path={}, msg={}", request.getRequestURI(), e.getMessage());
        return ResponseEntity.badRequest().body(new BaseResponse<>("999999", e.getMessage(), null));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<BaseResponse<Object>> onException(Exception e, HttpServletRequest request) {
        log.error("request error, path={}", request.getRequestURI(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(BaseResponse.failed(null));
    }
}
