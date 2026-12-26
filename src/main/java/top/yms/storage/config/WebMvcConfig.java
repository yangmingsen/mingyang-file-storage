package top.yms.storage.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import top.yms.storage.interceptor.AdminAuthInterceptor;
import top.yms.storage.interceptor.StorageAuthInterceptor;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final StorageAuthInterceptor storageAuthInterceptor;
    private final AdminAuthInterceptor adminAuthInterceptor;

    public WebMvcConfig(StorageAuthInterceptor storageAuthInterceptor,
                        AdminAuthInterceptor adminAuthInterceptor) {
        this.storageAuthInterceptor = storageAuthInterceptor;
        this.adminAuthInterceptor = adminAuthInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 业务接口（/file/storage/**）沿用 token/sysId/reqId 授权头校验
        registry.addInterceptor(storageAuthInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns("/error", "/admin/**");
        // 管理接口（/admin/**）走独立的管理员登录态，仅登录接口放行
        registry.addInterceptor(adminAuthInterceptor)
                .addPathPatterns("/admin/**")
                .excludePathPatterns("/admin/login");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // 允许前端开发端口及部署域名跨域调用（使用 Bearer token，不依赖 Cookie）
        registry.addMapping("/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .maxAge(3600);
    }
}
