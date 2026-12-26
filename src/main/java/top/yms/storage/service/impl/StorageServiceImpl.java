package top.yms.storage.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import top.yms.storage.component.IdWorker;
import top.yms.storage.config.StorageProperties;
import top.yms.storage.constants.StorageConstants;
import top.yms.storage.em.MsgCd;
import top.yms.storage.entity.BaseResponse;
import top.yms.storage.entity.DeleteResp;
import top.yms.storage.entity.FileMetaEntity;
import top.yms.storage.entity.FileMetaVo;
import top.yms.storage.entity.SystemQuotaEntity;
import top.yms.storage.entity.UploadResp;
import top.yms.storage.mapper.FileMetaMapper;
import top.yms.storage.mapper.SystemQuotaMapper;
import top.yms.storage.service.StorageService;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 传统阻塞式文件存储实现（运行于 Tomcat 虚拟线程）。
 * 集成：流式落盘 + MD5 秒传去重 + Range 断点下载 + 软删除回收站 + 系统容量配额。
 */
@Service
public class StorageServiceImpl implements StorageService {

    private static final Logger log = LoggerFactory.getLogger(StorageServiceImpl.class);
    private static final int HASH_LEN = 800;
    private static final int BUFFER_SIZE = 8192;

    private final StorageProperties properties;
    private final FileMetaMapper fileMetaMapper;
    private final SystemQuotaMapper quotaMapper;
    private final JdbcTemplate jdbcTemplate;
    private final IdWorker idWorker;
    private final AtomicInteger seqNum = new AtomicInteger(0);

    public StorageServiceImpl(StorageProperties properties, FileMetaMapper fileMetaMapper,
                              SystemQuotaMapper quotaMapper, JdbcTemplate jdbcTemplate, IdWorker idWorker) {
        this.properties = properties;
        this.fileMetaMapper = fileMetaMapper;
        this.quotaMapper = quotaMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.idWorker = idWorker;
    }

    @Override
    public BaseResponse<UploadResp> storage(MultipartFile filePart, HttpServletRequest request) {
        String filename = StringUtils.hasText(filePart.getOriginalFilename())
                ? filePart.getOriginalFilename() : "unnamed";
        String fileType = resolveContentType(filePart, filename);
        String sysId = (String) request.getAttribute(StorageConstants.ATTR_SYS_ID);
        try {
            UploadResp resp = persistFile(filePart::getInputStream, filename, fileType, sysId, null, null);
            return new BaseResponse<>(MsgCd.SUCCESS, resp);
        } catch (IllegalArgumentException e) {
            throw e; // 配额超限等交给全局异常处理器返回 400
        } catch (IOException e) {
            log.error("upload error, name={}", filename, e);
            throw new RuntimeException("write file error", e);
        }
    }

    /**
     * 公共落盘方法（供单片上传与分片合并复用）。
     * 先按 md5+size 秒传查重，命中直接返回已有 fileId；否则校验配额、落盘、写元数据。
     *
     * @param expectedMd5 客户端上报的整文件 MD5（可为空，落盘后会重新计算校验）
     * @param expectedSize 客户端上报的文件大小（可为空）
     * @return UploadResp（含 fileId、viewUrl、downloadUrl）
     */
    public UploadResp persistFile(InputStreamSource source, String filename, String fileType,
                                  String sysId, String expectedMd5, Long expectedSize) throws IOException {
        // 1) MD5 秒传查重
        if (StringUtils.hasText(expectedMd5)) {
            FileMetaEntity hit = findByMd5AndSize(expectedMd5, expectedSize);
            if (hit != null) {
                log.info("instant upload hit, md5={}, existing fileId={}", expectedMd5, hit.getFileId());
                return buildUploadResp(hit.getFileId());
            }
        }

        // 2) 计算最终路径
        long id = idWorker.nextId();
        String fileId = String.valueOf(id);
        String finalFileName = id + "_" + filename;
        String[] dirInfo = resolveDir(filename, finalFileName);
        Path filePath = Paths.get(dirInfo[0], finalFileName);

        // 3) 流式落盘并计算 MD5（合并场景可能已有 expectedMd5，仍以实际落盘为准）
        MessageDigest md5Digest = newMd5Digest();
        long size = writeToDisk(source, filePath, md5Digest);
        String md5 = bytesToHex(md5Digest.digest());

        // 4) 二次查重（无客户端 md5 时也能去重）：命中则删除刚落盘文件，复用已有记录
        FileMetaEntity hit = findByMd5AndSize(md5, size);
        if (hit != null) {
            try {
                Files.deleteIfExists(filePath);
            } catch (IOException ignore) {
            }
            log.info("dedup hit after write, md5={}, existing fileId={}", md5, hit.getFileId());
            return buildUploadResp(hit.getFileId());
        }

        // 5) 配额校验
        checkQuota(sysId, size);

        // 6) 写元数据
        FileMetaEntity meta = new FileMetaEntity();
        meta.setName(filename);
        meta.setPath(dirInfo[1]);
        meta.setFileId(fileId);
        meta.setSize(size);
        meta.setType(fileType);
        meta.setCreateTime(LocalDateTime.now());
        meta.setMd5(md5);
        meta.setSysId(sysId);
        meta.setDeleted(0);
        fileMetaMapper.insert(meta);

        log.info("upload success, fileId={}, name={}, size={}, path={}", fileId, filename, size, dirInfo[1]);
        return buildUploadResp(fileId);
    }

    @FunctionalInterface
    public interface InputStreamSource {
        InputStream open() throws IOException;
    }

    /** 计算落盘目录与相对路径，返回 [绝对路径, 相对路径] */
    public String[] resolveDir(String originalName, String finalFileName) {
        String root = properties.getBasePath();
        String strategy = properties.getWriteStrategy();
        if (StorageConstants.HASH_STRATEGY.equals(strategy) || StorageConstants.RING_STRATEGY.equals(strategy)) {
            int bucket = StorageConstants.RING_STRATEGY.equals(strategy)
                    ? getRingHashBucket() : Math.floorMod(originalName.hashCode(), HASH_LEN);
            String hashDir = String.format("hash3/%03d", bucket);
            return new String[]{Paths.get(root, hashDir).toString(), hashDir + "/" + finalFileName};
        }
        String datePath = LocalDate.now().toString().replace("-", "/");
        return new String[]{Paths.get(root, datePath).toString(), datePath + "/" + finalFileName};
    }

    @Override
    public ResponseEntity<?> download(String fileId) {
        return fileResponse(fileId, true, null);
    }

    @Override
    public ResponseEntity<?> download(String fileId, HttpServletRequest request) {
        return fileResponse(fileId, true, request);
    }

    @Override
    public ResponseEntity<?> preview(String fileId) {
        return fileResponse(fileId, false, null);
    }

    @Override
    public ResponseEntity<?> preview(String fileId, HttpServletRequest request) {
        return fileResponse(fileId, false, request);
    }

    @Override
    public BaseResponse<DeleteResp> delete(String fileId) {
        // 软删除：只标记 deleted=1，保留磁盘文件供回收站恢复
        FileMetaEntity meta = findActiveByFileId(fileId);
        if (meta == null) {
            return BaseResponse.failed(new DeleteResp(fileId));
        }
        meta.setDeleted(1);
        meta.setDeleteTime(LocalDateTime.now());
        fileMetaMapper.updateById(meta);
        log.info("soft delete success, fileId={}", fileId);
        return BaseResponse.success(new DeleteResp(fileId));
    }

    @Override
    public BaseResponse<FileMetaVo> getFileMeta(String fileId) {
        FileMetaEntity meta = findActiveByFileId(fileId);
        if (meta == null) {
            return new BaseResponse<>(MsgCd.FAILED, new FileMetaVo());
        }
        FileMetaVo vo = new FileMetaVo();
        BeanUtils.copyProperties(meta, vo);
        vo.setAbsolutePath(Paths.get(properties.getBasePath(), meta.getPath()).toString());
        return new BaseResponse<>(MsgCd.SUCCESS, vo);
    }

    private ResponseEntity<?> fileResponse(String fileId, boolean attachment, HttpServletRequest request) {
        FileMetaEntity meta = findActiveByFileId(fileId);
        if (meta == null) {
            return ResponseEntity.notFound().build();
        }
        Path filePath = Paths.get(properties.getBasePath(), meta.getPath());
        if (!Files.exists(filePath)) {
            log.warn("file not found on disk, fileId={}, path={}", fileId, filePath);
            return ResponseEntity.notFound().build();
        }
        Resource resource = new FileSystemResource(filePath);
        MediaType mediaType = parseMediaType(meta.getType());
        long contentLength;
        try {
            contentLength = resource.contentLength();
        } catch (IOException e) {
            return ResponseEntity.notFound().build();
        }

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes");
        if (attachment) {
            builder.header(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"" + String.valueOf(meta.getName()).replace("\"", "'") + "\"");
        }

        // Range 断点下载：支持 bytes=start-end / bytes=start- / bytes=-suffix
        String range = request == null ? null : request.getHeader(HttpHeaders.RANGE);
        long[] rangePair = parseRange(range, contentLength);
        if (rangePair != null) {
            if (rangePair[0] < 0) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header(HttpHeaders.CONTENT_RANGE, "bytes */" + contentLength)
                        .build();
            }
            long start = rangePair[0];
            long end = rangePair[1];
            try {
                InputStream sliced = new RangeInputStream(Files.newInputStream(filePath), start, end - start + 1);
                return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                        .contentType(mediaType)
                        .contentLength(end - start + 1)
                        .header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + contentLength)
                        .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                        .body(new InputStreamResource(sliced));
            } catch (IOException e) {
                return ResponseEntity.notFound().build();
            }
        }

        return builder.contentLength(contentLength).body(resource);
    }

    /** 限定读取范围的输入流，配合 InputStreamResource 实现 Range 响应且避免 Jackson 序列化问题 */
    private static class RangeInputStream extends java.io.FilterInputStream {
        private long remaining;
        RangeInputStream(InputStream in, long skip, long length) throws IOException {
            super(in);
            long skipped = 0;
            while (skipped < skip) {
                long n = in.skip(skip - skipped);
                if (n <= 0) break;
                skipped += n;
            }
            this.remaining = length;
        }
        @Override
        public int read() throws IOException {
            if (remaining <= 0) return -1;
            int b = super.read();
            if (b >= 0) remaining--;
            return b;
        }
        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) return -1;
            int n = super.read(b, off, (int) Math.min(len, remaining));
            if (n > 0) remaining -= n;
            return n;
        }
    }

    /** 返回 [start, end]；范围非法返回 [-1, -1]；无 Range 返回 null */
    public long[] parseRange(String range, long total) {
        if (!StringUtils.hasText(range) || !range.startsWith("bytes=") || total <= 0) {
            return null;
        }
        String spec = range.substring("bytes=".length()).trim();
        int dash = spec.indexOf('-');
        if (dash <= 0 && dash != spec.length() - 1) {
            return new long[]{-1, -1};
        }
        try {
            long start, end;
            if (dash == 0) {
                // bytes=-500 取末尾 500 字节
                long suffix = Long.parseLong(spec.substring(1).trim());
                if (suffix <= 0) return new long[]{-1, -1};
                start = Math.max(0, total - suffix);
                end = total - 1;
            } else {
                start = Long.parseLong(spec.substring(0, dash).trim());
                String endStr = spec.substring(dash + 1).trim();
                end = endStr.isEmpty() ? total - 1 : Long.parseLong(endStr);
                end = Math.min(end, total - 1);
            }
            if (start < 0 || start >= total || end < start) return new long[]{-1, -1};
            return new long[]{start, end};
        } catch (NumberFormatException e) {
            return new long[]{-1, -1};
        }
    }

    public FileMetaEntity findActiveByFileId(String fileId) {
        return fileMetaMapper.selectOne(
                new LambdaQueryWrapper<FileMetaEntity>()
                        .eq(FileMetaEntity::getFileId, fileId)
                        .eq(FileMetaEntity::getDeleted, 0)
                        .last("LIMIT 1"));
    }

    public FileMetaEntity findByMd5AndSize(String md5, Long size) {
        if (!StringUtils.hasText(md5)) return null;
        LambdaQueryWrapper<FileMetaEntity> qw = new LambdaQueryWrapper<FileMetaEntity>()
                .eq(FileMetaEntity::getMd5, md5)
                .eq(FileMetaEntity::getDeleted, 0);
        if (size != null) {
            qw.eq(FileMetaEntity::getSize, size);
        }
        qw.orderByAsc(FileMetaEntity::getId).last("LIMIT 1");
        return fileMetaMapper.selectOne(qw);
    }

    /** 配额校验，超限时抛 IllegalArgumentException（由全局异常处理器转 400） */
    public void checkQuota(String sysId, long addSize) {
        if (!StringUtils.hasText(sysId)) return;
        SystemQuotaEntity quota = quotaMapper.selectOne(
                new LambdaQueryWrapper<SystemQuotaEntity>()
                        .eq(SystemQuotaEntity::getSysId, sysId)
                        .eq(SystemQuotaEntity::getEnabled, 1)
                        .last("LIMIT 1"));
        if (quota == null) return;
        if (quota.getMaxSize() != null && quota.getMaxSize() > 0) {
            Long used = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(SUM(size),0) FROM t_file_meta WHERE sys_id=? AND deleted=0",
                    Long.class, sysId);
            long current = used == null ? 0 : used;
            if (current + addSize > quota.getMaxSize()) {
                throw new IllegalArgumentException("系统 " + sysId + " 存储容量配额超限（上限 "
                        + quota.getMaxSize() + " 字节，已用 " + current + "）");
            }
        }
        if (quota.getMaxFiles() != null && quota.getMaxFiles() > 0) {
            Long count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM t_file_meta WHERE sys_id=? AND deleted=0",
                    Long.class, sysId);
            long current = count == null ? 0 : count;
            if (current + 1 > quota.getMaxFiles()) {
                throw new IllegalArgumentException("系统 " + sysId + " 文件数配额超限（上限 "
                        + quota.getMaxFiles() + "，已用 " + current + "）");
            }
        }
    }

    public UploadResp buildUploadResp(String fileId) {
        String urlPrefix = normalizeBaseUrl(properties.getBaseUrl());
        UploadResp resp = new UploadResp();
        resp.setFileId(fileId);
        resp.setViewUrl(urlPrefix + "preview/" + fileId);
        resp.setDownloadUrl(urlPrefix + "download/" + fileId);
        return resp;
    }

    public String getBasePath() {
        return properties.getBasePath();
    }

    private String resolveContentType(MultipartFile filePart, String filename) {
        String contentType = filePart.getContentType();
        if (StringUtils.hasText(contentType)) {
            return contentType;
        }
        try {
            String guessed = Files.probeContentType(Paths.get(filename));
            if (StringUtils.hasText(guessed)) {
                return guessed;
            }
        } catch (Exception e) {
            log.warn("probe content type error, filename={}", filename, e);
        }
        return MediaType.APPLICATION_OCTET_STREAM_VALUE;
    }

    private MediaType parseMediaType(String raw) {
        try {
            return StringUtils.hasText(raw) ? MediaType.parseMediaType(raw) : MediaType.APPLICATION_OCTET_STREAM;
        } catch (Exception e) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    private long writeToDisk(InputStreamSource source, Path filePath, MessageDigest md5Digest) throws IOException {
        Files.createDirectories(filePath.getParent());
        long total = 0;
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream in = source.open();
             OutputStream out = Files.newOutputStream(filePath,
                     StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
                md5Digest.update(buffer, 0, len);
                total += len;
            }
        }
        return total;
    }

    private MessageDigest newMd5Digest() {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 not available", e);
        }
    }

    public static String bytesToHex(byte[] hash) {
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) {
                sb.append('0');
            }
            sb.append(hex);
        }
        return sb.toString();
    }

    private int getRingHashBucket() {
        return Math.floorMod(seqNum.getAndIncrement(), HASH_LEN);
    }

    private String normalizeBaseUrl(String baseUrl) {
        if (!StringUtils.hasText(baseUrl)) {
            return "";
        }
        return baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
    }
}
