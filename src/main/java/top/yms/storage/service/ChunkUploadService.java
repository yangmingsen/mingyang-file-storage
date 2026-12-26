package top.yms.storage.service;

import org.springframework.web.multipart.MultipartFile;
import top.yms.storage.entity.UploadResp;
import top.yms.storage.entity.admin.ChunkInitVo;

import java.io.IOException;
import java.util.List;

/** 分片上传与断点续传服务 */
public interface ChunkUploadService {

    ChunkInitVo init(String fileName, long fileSize, long chunkSize, String md5, String sysId);

    List<Integer> status(String sessionId);

    void uploadChunk(String sessionId, int chunkIndex, MultipartFile file) throws IOException;

    UploadResp complete(String sessionId) throws IOException;

    void abort(String sessionId);
}
