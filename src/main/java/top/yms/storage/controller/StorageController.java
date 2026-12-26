package top.yms.storage.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import top.yms.storage.entity.BaseResponse;
import top.yms.storage.entity.DeleteResp;
import top.yms.storage.entity.FileMetaVo;
import top.yms.storage.entity.UploadResp;
import top.yms.storage.service.StorageService;

/**
 * 接口路径、HTTP 方法、参数名与旧版完全一致，存量客户端无需改动。
 */
@RestController
@RequestMapping("/file/storage")
public class StorageController {

    private final StorageService storageService;

    public StorageController(StorageService storageService) {
        this.storageService = storageService;
    }

    @PostMapping("/upload")
    public BaseResponse<UploadResp> upload(@RequestPart("file") MultipartFile filePart, HttpServletRequest request) {
        return storageService.storage(filePart, request);
    }

    @GetMapping("/download/{id}")
    public ResponseEntity<?> download(@PathVariable String id, HttpServletRequest request) {
        return storageService.download(id, request);
    }

    @GetMapping("/preview/{id}")
    public ResponseEntity<?> preview(@PathVariable String id, HttpServletRequest request) {
        return storageService.preview(id, request);
    }

    @DeleteMapping("/delete/{id}")
    public BaseResponse<DeleteResp> delete(@PathVariable String id) {
        return storageService.delete(id);
    }

    @GetMapping("/get-meta-info/{id}")
    public BaseResponse<FileMetaVo> getFileMetaInfo(@PathVariable String id) {
        return storageService.getFileMeta(id);
    }
}
