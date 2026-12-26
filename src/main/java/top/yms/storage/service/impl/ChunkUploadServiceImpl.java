package top.yms.storage.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import top.yms.storage.config.StorageProperties;
import top.yms.storage.entity.FileMetaEntity;
import top.yms.storage.entity.UploadChunkEntity;
import top.yms.storage.entity.UploadResp;
import top.yms.storage.entity.UploadSessionEntity;
import top.yms.storage.entity.admin.ChunkInitVo;
import top.yms.storage.mapper.UploadChunkMapper;
import top.yms.storage.mapper.UploadSessionMapper;
import top.yms.storage.service.ChunkUploadService;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** 分片上传：临时分片落 basePath/.upload_tmp/{sessionId}/，合并后调用 StorageServiceImpl.persistFile 复用秒传/配额/元数据 */
@Service
public class ChunkUploadServiceImpl implements ChunkUploadService {

    private static final Logger log = LoggerFactory.getLogger(ChunkUploadServiceImpl.class);
    private static final String STATUS_UPLOADING = "UPLOADING";
    private static final String STATUS_DONE = "DONE";
    private static final String STATUS_ABORTED = "ABORTED";
    private static final int BUFFER_SIZE = 8192;

    private final StorageProperties properties;
    private final StorageServiceImpl storageService;
    private final UploadSessionMapper sessionMapper;
    private final UploadChunkMapper chunkMapper;

    public ChunkUploadServiceImpl(StorageProperties properties, StorageServiceImpl storageService,
                                  UploadSessionMapper sessionMapper, UploadChunkMapper chunkMapper) {
        this.properties = properties;
        this.storageService = storageService;
        this.sessionMapper = sessionMapper;
        this.chunkMapper = chunkMapper;
    }

    @Override
    public ChunkInitVo init(String fileName, long fileSize, long chunkSize, String md5, String sysId) {
        if (!StringUtils.hasText(fileName)) {
            throw new IllegalArgumentException("fileName 不能为空");
        }
        if (fileSize <= 0 || chunkSize <= 0) {
            throw new IllegalArgumentException("fileSize 与 chunkSize 必须大于 0");
        }
        // 秒传命中：客户端已提供整文件 MD5，直接查重
        if (StringUtils.hasText(md5)) {
            FileMetaEntity hit = storageService.findByMd5AndSize(md5, fileSize);
            if (hit != null) {
                log.info("chunk init instant hit, md5={}, fileId={}", md5, hit.getFileId());
                ChunkInitVo vo = new ChunkInitVo();
                vo.setInstant(true);
                vo.setUploadResp(storageService.buildUploadResp(hit.getFileId()));
                return vo;
            }
        }
        int totalChunks = (int) ((fileSize + chunkSize - 1) / chunkSize);
        String sessionId = UUID.randomUUID().toString().replace("-", "");
        UploadSessionEntity session = new UploadSessionEntity();
        session.setSessionId(sessionId);
        session.setFileName(fileName);
        session.setFileSize(fileSize);
        session.setChunkSize(chunkSize);
        session.setTotalChunks(totalChunks);
        session.setMd5(md5);
        session.setStatus(STATUS_UPLOADING);
        session.setSysId(sysId);
        session.setCreateTime(LocalDateTime.now());
        session.setUpdateTime(LocalDateTime.now());
        sessionMapper.insert(session);

        ChunkInitVo vo = new ChunkInitVo();
        vo.setInstant(false);
        vo.setSessionId(sessionId);
        vo.setTotalChunks(totalChunks);
        vo.setChunkSize(chunkSize);
        vo.setUploadedChunks(new ArrayList<>());
        return vo;
    }

    @Override
    public List<Integer> status(String sessionId) {
        UploadSessionEntity session = getSession(sessionId);
        return uploadedChunks(sessionId, session.getTotalChunks());
    }

    @Override
    public void uploadChunk(String sessionId, int chunkIndex, MultipartFile file) throws IOException {
        UploadSessionEntity session = getSession(sessionId);
        if (!STATUS_UPLOADING.equals(session.getStatus())) {
            throw new IllegalArgumentException("上传会话状态非法: " + session.getStatus());
        }
        if (chunkIndex < 0 || chunkIndex >= session.getTotalChunks()) {
            throw new IllegalArgumentException("chunkIndex 越界: " + chunkIndex);
        }
        Path chunkPath = chunkFilePath(sessionId, chunkIndex);
        Files.createDirectories(chunkPath.getParent());
        try (InputStream in = file.getInputStream();
             OutputStream out = Files.newOutputStream(chunkPath,
                     StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            byte[] buf = new byte[BUFFER_SIZE];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
        }
        // 幂等记录：已存在则忽略（断点续传重传同一分片不报错）
        Long exists = chunkMapper.selectCount(new LambdaQueryWrapper<UploadChunkEntity>()
                .eq(UploadChunkEntity::getSessionId, sessionId)
                .eq(UploadChunkEntity::getChunkIndex, chunkIndex));
        if (exists == null || exists == 0) {
            UploadChunkEntity chunk = new UploadChunkEntity();
            chunk.setSessionId(sessionId);
            chunk.setChunkIndex(chunkIndex);
            chunk.setChunkSize(file.getSize());
            chunk.setCreateTime(LocalDateTime.now());
            chunkMapper.insert(chunk);
        }
        session.setUpdateTime(LocalDateTime.now());
        sessionMapper.updateById(session);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UploadResp complete(String sessionId) throws IOException {
        UploadSessionEntity session = getSession(sessionId);
        if (!STATUS_UPLOADING.equals(session.getStatus())) {
            throw new IllegalArgumentException("上传会话状态非法: " + session.getStatus());
        }
        List<Integer> uploaded = uploadedChunks(sessionId, session.getTotalChunks());
        if (uploaded.size() != session.getTotalChunks()) {
            throw new IllegalArgumentException("分片未全部上传：已传 " + uploaded.size()
                    + " / 共 " + session.getTotalChunks());
        }

        // 按序合并分片到一个临时完整文件，再复用 persistFile（秒传/配额/元数据/最终落盘）
        Path merged = tmpDir(sessionId).resolve("_merged");
        Files.createDirectories(merged.getParent());
        try (OutputStream out = Files.newOutputStream(merged,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            byte[] buf = new byte[BUFFER_SIZE];
            for (int i = 0; i < session.getTotalChunks(); i++) {
                Path part = chunkFilePath(sessionId, i);
                if (!Files.exists(part)) {
                    throw new IOException("分片文件缺失: " + part);
                }
                try (InputStream in = Files.newInputStream(part)) {
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                    }
                }
            }
        }

        String contentType = guessContentType(session.getFileName());
        UploadResp resp;
        try (InputStream mergedIn = Files.newInputStream(merged)) {
            resp = storageService.persistFile(() -> mergedIn, session.getFileName(), contentType,
                    session.getSysId(), session.getMd5(), session.getFileSize());
        } finally {
            cleanup(sessionId);
        }

        session.setStatus(STATUS_DONE);
        session.setFileId(resp.getFileId());
        session.setUpdateTime(LocalDateTime.now());
        sessionMapper.updateById(session);
        log.info("chunk upload complete, sessionId={}, fileId={}", sessionId, resp.getFileId());
        return resp;
    }

    @Override
    public void abort(String sessionId) {
        UploadSessionEntity session = sessionMapper.selectOne(
                new LambdaQueryWrapper<UploadSessionEntity>()
                        .eq(UploadSessionEntity::getSessionId, sessionId).last("LIMIT 1"));
        if (session == null) return;
        cleanup(sessionId);
        session.setStatus(STATUS_ABORTED);
        session.setUpdateTime(LocalDateTime.now());
        sessionMapper.updateById(session);
    }

    /** 清理过期会话（供运维定时任务调用，默认清理 24 小时前的 UPLOADING 会话） */
    public int cleanupExpiredSessions(int hours) {
        LocalDateTime before = LocalDateTime.now().minusHours(hours);
        List<UploadSessionEntity> expired = sessionMapper.selectList(
                new LambdaQueryWrapper<UploadSessionEntity>()
                        .eq(UploadSessionEntity::getStatus, STATUS_UPLOADING)
                        .lt(UploadSessionEntity::getCreateTime, before));
        for (UploadSessionEntity s : expired) {
            abort(s.getSessionId());
        }
        return expired.size();
    }

    private UploadSessionEntity getSession(String sessionId) {
        UploadSessionEntity session = sessionMapper.selectOne(
                new LambdaQueryWrapper<UploadSessionEntity>()
                        .eq(UploadSessionEntity::getSessionId, sessionId).last("LIMIT 1"));
        if (session == null) {
            throw new IllegalArgumentException("上传会话不存在: " + sessionId);
        }
        return session;
    }

    private List<Integer> uploadedChunks(String sessionId, int totalChunks) {
        return chunkMapper.selectList(new LambdaQueryWrapper<UploadChunkEntity>()
                        .eq(UploadChunkEntity::getSessionId, sessionId)
                        .orderByAsc(UploadChunkEntity::getChunkIndex))
                .stream().map(UploadChunkEntity::getChunkIndex)
                .filter(i -> i >= 0 && i < totalChunks)
                .distinct().sorted(Comparator.naturalOrder()).collect(Collectors.toList());
    }

    private Path tmpDir(String sessionId) {
        return Paths.get(properties.getBasePath(), ".upload_tmp", sessionId);
    }

    private Path chunkFilePath(String sessionId, int chunkIndex) {
        return tmpDir(sessionId).resolve(String.valueOf(chunkIndex));
    }

    private void cleanup(String sessionId) {
        Path dir = tmpDir(sessionId);
        if (Files.exists(dir)) {
            try (java.util.stream.Stream<Path> paths = Files.walk(dir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (IOException ignore) { }
                });
            } catch (IOException e) {
                log.warn("cleanup tmp dir error, dir={}", dir, e);
            }
        }
        chunkMapper.delete(new LambdaQueryWrapper<UploadChunkEntity>()
                .eq(UploadChunkEntity::getSessionId, sessionId));
    }

    private String guessContentType(String filename) {
        try {
            String guessed = Files.probeContentType(Paths.get(filename));
            return StringUtils.hasText(guessed) ? guessed : "application/octet-stream";
        } catch (Exception e) {
            return "application/octet-stream";
        }
    }
}
