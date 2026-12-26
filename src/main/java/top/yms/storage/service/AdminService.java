package top.yms.storage.service;

import top.yms.storage.entity.BaseResponse;
import top.yms.storage.entity.DeleteResp;
import top.yms.storage.entity.AuthorizedSystemEntity;
import top.yms.storage.entity.RequestLogEntity;
import top.yms.storage.entity.admin.AdminFileVo;
import top.yms.storage.entity.admin.AdminSystemDto;
import top.yms.storage.entity.admin.OverviewVo;
import top.yms.storage.entity.admin.PageResult;

import java.util.List;

/** 管理后台服务接口 */
public interface AdminService {

    OverviewVo overview();

    PageResult<AdminFileVo> listFiles(int page, int size, String keyword, String sysId,
                                      String startDate, String endDate);

    BaseResponse<DeleteResp> deleteFile(String fileId);

    List<AuthorizedSystemEntity> listSystems();

    void createSystem(AdminSystemDto dto);

    void updateSystem(Long id, AdminSystemDto dto);

    void deleteSystem(Long id);

    PageResult<RequestLogEntity> listLogs(int page, int size, String reqSysId, String reqPath,
                                          String startDate, String endDate);

    /** 回收站列表（软删除的文件） */
    PageResult<AdminFileVo> listRecycle(int page, int size, String keyword);

    /** 从回收站恢复文件 */
    void restoreFile(String fileId);

    /** 彻底删除文件（删磁盘 + 删元数据） */
    void purgeFile(String fileId);

    /** 清空回收站 */
    int emptyRecycle();

    /** 磁盘与数据库一致性巡检 */
    top.yms.storage.entity.admin.InspectVo inspect();

    /** 各系统配额与用量 */
    List<top.yms.storage.entity.admin.QuotaVo> listQuotas();

    /** 设置系统配额（maxSize/maxFiles 为 0 表示不限） */
    void saveQuota(String sysId, long maxSize, int maxFiles, boolean enabled);

    /** 删除系统配额配置 */
    void deleteQuota(String sysId);
}
