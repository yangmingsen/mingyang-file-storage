package top.yms.storage.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import top.yms.storage.constants.StorageConstants;
import top.yms.storage.entity.BaseResponse;
import top.yms.storage.entity.UploadResp;
import top.yms.storage.entity.admin.ChunkInitVo;
import top.yms.storage.service.ChunkUploadService;

import java.util.List;

/** 分片上传与断点续传接口（走业务授权头，写入 t_request_log） */
@RestController
@RequestMapping("/file/storage/chunk")
public class ChunkUploadController {

    private final ChunkUploadService chunkUploadService;

    public ChunkUploadController(ChunkUploadService chunkUploadService) {
        this.chunkUploadService = chunkUploadService;
    }

    public static class InitReq {
        private String fileName;
        private long fileSize;
        private long chunkSize;
        private String md5;

        public String getFileName() { return fileName; }
        public void setFileName(String fileName) { this.fileName = fileName; }
        public long getFileSize() { return fileSize; }
        public void setFileSize(long fileSize) { this.fileSize = fileSize; }
        public long getChunkSize() { return chunkSize; }
        public void setChunkSize(long chunkSize) { this.chunkSize = chunkSize; }
        public String getMd5() { return md5; }
        public void setMd5(String md5) { this.md5 = md5; }
    }

    @PostMapping("/init")
    public BaseResponse<ChunkInitVo> init(@RequestBody InitReq req, HttpServletRequest request) {
        String sysId = (String) request.getAttribute(StorageConstants.ATTR_SYS_ID);
        return BaseResponse.success(chunkUploadService.init(
                req.getFileName(), req.getFileSize(), req.getChunkSize(), req.getMd5(), sysId));
    }

    @GetMapping("/status")
    public BaseResponse<List<Integer>> status(@RequestParam String sessionId) {
        return BaseResponse.success(chunkUploadService.status(sessionId));
    }

    @PostMapping("/upload")
    public BaseResponse<Object> upload(@RequestParam String sessionId,
                                       @RequestParam int chunkIndex,
                                       @RequestPart("file") MultipartFile file) throws Exception {
        chunkUploadService.uploadChunk(sessionId, chunkIndex, file);
        return BaseResponse.success(null);
    }

    @PostMapping("/complete")
    public BaseResponse<UploadResp> complete(@RequestParam String sessionId) throws Exception {
        return BaseResponse.success(chunkUploadService.complete(sessionId));
    }

    @DeleteMapping("/abort")
    public BaseResponse<Object> abort(@RequestParam String sessionId) {
        chunkUploadService.abort(sessionId);
        return BaseResponse.success(null);
    }
}
