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
}
