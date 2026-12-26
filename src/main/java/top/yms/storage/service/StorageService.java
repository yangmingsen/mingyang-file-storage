package top.yms.storage.service;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import top.yms.storage.entity.BaseResponse;
import top.yms.storage.entity.DeleteResp;
import top.yms.storage.entity.FileMetaVo;
import top.yms.storage.entity.UploadResp;

/**
 * 传统阻塞式文件存储服务接口（运行于 Tomcat 虚拟线程）。
 */
public interface StorageService {

    BaseResponse<UploadResp> storage(MultipartFile file, HttpServletRequest request);

    ResponseEntity<Resource> download(String fileId);

    ResponseEntity<Resource> preview(String fileId);

    BaseResponse<DeleteResp> delete(String fileId);

    BaseResponse<FileMetaVo> getFileMeta(String fileId);
}
