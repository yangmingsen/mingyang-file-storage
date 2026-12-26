package top.yms.storage.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.yms.storage.component.AdminTokenService;
import top.yms.storage.config.AdminProperties;
import top.yms.storage.entity.AuthorizedSystemEntity;
import top.yms.storage.entity.BaseResponse;
import top.yms.storage.entity.DeleteResp;
import top.yms.storage.entity.RequestLogEntity;
import top.yms.storage.entity.admin.AdminFileVo;
import top.yms.storage.entity.admin.AdminSystemDto;
import top.yms.storage.entity.admin.InspectVo;
import top.yms.storage.entity.admin.OverviewVo;
import top.yms.storage.entity.admin.PageResult;
import top.yms.storage.entity.admin.QuotaDto;
import top.yms.storage.entity.admin.QuotaVo;
import top.yms.storage.service.AdminService;

import java.util.List;

/** 管理后台接口（走 admin 登录态，与业务 /file/storage/** 的授权头体系隔离） */
@RestController
@RequestMapping("/admin")
public class AdminController {

    private final AdminService adminService;
    private final AdminTokenService tokenService;
    private final AdminProperties adminProperties;

    public AdminController(AdminService adminService, AdminTokenService tokenService,
                           AdminProperties adminProperties) {
        this.adminService = adminService;
        this.tokenService = tokenService;
        this.adminProperties = adminProperties;
    }

    public static class LoginReq {
        private String username;
        private String password;

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }
    }

    public static class LoginResp {
        private String token;
        private String username;

        public LoginResp(String token, String username) {
            this.token = token;
            this.username = username;
        }

        public String getToken() {
            return token;
        }

        public void setToken(String token) {
            this.token = token;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }
    }

    @PostMapping("/login")
    public BaseResponse<LoginResp> login(@RequestBody LoginReq req) {
        if (!tokenService.checkCredentials(req.getUsername(), req.getPassword())) {
            return new BaseResponse<>("999999", "用户名或密码错误", null);
        }
        return BaseResponse.success(new LoginResp(
                tokenService.issue(adminProperties.getUsername()), adminProperties.getUsername()));
    }

    @GetMapping("/me")
    public BaseResponse<String> me() {
        return BaseResponse.success(adminProperties.getUsername());
    }

    @GetMapping("/overview")
    public BaseResponse<OverviewVo> overview() {
        return BaseResponse.success(adminService.overview());
    }

    @GetMapping("/files")
    public BaseResponse<PageResult<AdminFileVo>> listFiles(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String sysId,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate) {
        return BaseResponse.success(adminService.listFiles(page, size, keyword, sysId, startDate, endDate));
    }

    @DeleteMapping("/files/{fileId}")
    public BaseResponse<DeleteResp> deleteFile(@PathVariable String fileId) {
        return adminService.deleteFile(fileId);
    }

    @GetMapping("/systems")
    public BaseResponse<List<AuthorizedSystemEntity>> listSystems() {
        return BaseResponse.success(adminService.listSystems());
    }

    @PostMapping("/systems")
    public BaseResponse<Object> createSystem(@RequestBody AdminSystemDto dto) {
        adminService.createSystem(dto);
        return BaseResponse.success(null);
    }

    @PutMapping("/systems/{id}")
    public BaseResponse<Object> updateSystem(@PathVariable Long id, @RequestBody AdminSystemDto dto) {
        adminService.updateSystem(id, dto);
        return BaseResponse.success(null);
    }

    @DeleteMapping("/systems/{id}")
    public BaseResponse<Object> deleteSystem(@PathVariable Long id) {
        adminService.deleteSystem(id);
        return BaseResponse.success(null);
    }

    @GetMapping("/logs")
    public BaseResponse<PageResult<RequestLogEntity>> listLogs(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String reqSysId,
            @RequestParam(required = false) String reqPath,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate) {
        return BaseResponse.success(adminService.listLogs(page, size, reqSysId, reqPath, startDate, endDate));
    }

    /** 回收站列表 */
    @GetMapping("/recycle")
    public BaseResponse<PageResult<AdminFileVo>> listRecycle(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword) {
        return BaseResponse.success(adminService.listRecycle(page, size, keyword));
    }

    /** 恢复回收站文件 */
    @PostMapping("/recycle/restore")
    public BaseResponse<Object> restoreFile(@RequestParam String fileId) {
        adminService.restoreFile(fileId);
        return BaseResponse.success(null);
    }

    /** 彻底删除（不可恢复） */
    @DeleteMapping("/recycle/{fileId}")
    public BaseResponse<Object> purgeFile(@PathVariable String fileId) {
        adminService.purgeFile(fileId);
        return BaseResponse.success(null);
    }

    /** 清空回收站 */
    @DeleteMapping("/recycle")
    public BaseResponse<Object> emptyRecycle() {
        return BaseResponse.success(adminService.emptyRecycle());
    }

    /** 磁盘与数据库一致性巡检 */
    @GetMapping("/inspect")
    public BaseResponse<InspectVo> inspect() {
        return BaseResponse.success(adminService.inspect());
    }

    /** 各系统配额与用量 */
    @GetMapping("/quotas")
    public BaseResponse<List<QuotaVo>> listQuotas() {
        return BaseResponse.success(adminService.listQuotas());
    }

    /** 设置系统配额 */
    @PutMapping("/quotas")
    public BaseResponse<Object> saveQuota(@RequestBody QuotaDto dto) {
        adminService.saveQuota(dto.getSysId(), dto.getMaxSize(), dto.getMaxFiles(), dto.isEnabled());
        return BaseResponse.success(null);
    }

    /** 删除系统配额配置 */
    @DeleteMapping("/quotas")
    public BaseResponse<Object> deleteQuota(@RequestParam String sysId) {
        adminService.deleteQuota(sysId);
        return BaseResponse.success(null);
    }
}
