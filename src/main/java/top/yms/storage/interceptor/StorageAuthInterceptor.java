package top.yms.storage.interceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;
import top.yms.storage.constants.StorageConstants;
import top.yms.storage.entity.RequestLogEntity;
import top.yms.storage.mapper.RequestLogMapper;
import top.yms.storage.service.StorageValidateService;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 鉴权与请求日志拦截器，替代旧版 WebFlux 的 AuthenticationFilter + 静态 RequestContextCache。
 *
 * <p>新方式：基于 Spring MVC HandlerInterceptor + Servlet 请求作用域属性（request attribute）
 * 传递 sysId / reqId，请求结束自动释放，无静态 Map、无后台清理线程、无 Reactor Context 复杂度。
 *
 * <p>行为与旧版保持一致：
 * <ul>
 *   <li>免鉴权前缀（filter.excludePath，download/preview）直接放行，请求日志记为 unknown；</li>
 *   <li>其余请求必须有 token / sysId / reqId，缺失返回 400，令牌不匹配返回 401；</li>
 *   <li>鉴权通过后记录 t_request_log。</li>
 * </ul>
 */
@Component
public class StorageAuthInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StorageAuthInterceptor.class);

    private final StorageValidateService storageValidateService;
    private final RequestLogMapper requestLogMapper;

    @Value("${filter.excludePath:}")
    private String excludePath;

    public StorageAuthInterceptor(StorageValidateService storageValidateService,
                                  RequestLogMapper requestLogMapper) {
        this.storageValidateService = storageValidateService;
        this.requestLogMapper = requestLogMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();

        if (inExcludePath(path)) {
            saveRequestLog(newReqId(), "unknown", path);
            return true;
        }

        String token = request.getHeader(StorageConstants.REQ_TOKEN);
        String sysId = request.getHeader(StorageConstants.SYS_ID);
        String reqId = request.getHeader(StorageConstants.REQ_ID);
        if (!StringUtils.hasText(token) || !StringUtils.hasText(sysId) || !StringUtils.hasText(reqId)) {
            log.info("missing auth headers, path={}", path);
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return false;
        }
        if (!storageValidateService.validate(sysId, token)) {
            log.info("invalid token, sysId={}, path={}", sysId, path);
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }

        // 放入请求作用域，供 Controller 读取 sysId 写入 t_file_meta.sys_id
        request.setAttribute(StorageConstants.ATTR_SYS_ID, sysId);
        request.setAttribute(StorageConstants.ATTR_REQ_ID, reqId);
        saveRequestLog(reqId, sysId, path);
        return true;
    }

    private boolean inExcludePath(String path) {
        if (!StringUtils.hasText(excludePath)) {
            return false;
        }
        for (String prefix : excludePath.split(",")) {
            String p = prefix.trim();
            if (!p.isEmpty() && path.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    private String newReqId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /** 请求日志写入失败不应影响文件主流程 */
    private void saveRequestLog(String reqId, String sysId, String path) {
        try {
            RequestLogEntity entity = new RequestLogEntity();
            entity.setReqId(reqId);
            entity.setReqSysId(sysId);
            entity.setReqPath(path);
            entity.setCreateTime(LocalDateTime.now());
            requestLogMapper.insert(entity);
        } catch (Exception e) {
            log.error("save request log error, reqId={}, sysId={}, path={}", reqId, sysId, path, e);
        }
    }
}
