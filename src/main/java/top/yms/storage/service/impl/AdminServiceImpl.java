package top.yms.storage.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import top.yms.storage.config.StorageProperties;
import top.yms.storage.entity.AuthorizedSystemEntity;
import top.yms.storage.entity.BaseResponse;
import top.yms.storage.entity.DeleteResp;
import top.yms.storage.entity.FileMetaEntity;
import top.yms.storage.entity.RequestLogEntity;
import top.yms.storage.entity.SystemQuotaEntity;
import top.yms.storage.entity.admin.AdminFileVo;
import top.yms.storage.entity.admin.AdminSystemDto;
import top.yms.storage.entity.admin.InspectVo;
import top.yms.storage.entity.admin.OverviewVo;
import top.yms.storage.entity.admin.PageResult;
import top.yms.storage.entity.admin.QuotaVo;
import top.yms.storage.mapper.AuthorizedSystemMapper;
import top.yms.storage.mapper.FileMetaMapper;
import top.yms.storage.mapper.RequestLogMapper;
import top.yms.storage.mapper.SystemQuotaMapper;
import top.yms.storage.service.AdminService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

@Service
public class AdminServiceImpl implements AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminServiceImpl.class);
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final int INSPECT_SAMPLE_LIMIT = 100;

    private final JdbcTemplate jdbcTemplate;
    private final FileMetaMapper fileMetaMapper;
    private final AuthorizedSystemMapper authorizedSystemMapper;
    private final RequestLogMapper requestLogMapper;
    private final SystemQuotaMapper quotaMapper;
    private final StorageProperties properties;
    private final StorageServiceImpl storageService;

    @Value("${filter.excludePath:}")
    private String excludePath;

    public AdminServiceImpl(JdbcTemplate jdbcTemplate, FileMetaMapper fileMetaMapper,
                            AuthorizedSystemMapper authorizedSystemMapper, RequestLogMapper requestLogMapper,
                            SystemQuotaMapper quotaMapper, StorageProperties properties,
                            StorageServiceImpl storageService) {
        this.jdbcTemplate = jdbcTemplate;
        this.fileMetaMapper = fileMetaMapper;
        this.authorizedSystemMapper = authorizedSystemMapper;
        this.requestLogMapper = requestLogMapper;
        this.quotaMapper = quotaMapper;
        this.properties = properties;
        this.storageService = storageService;
    }

    @Override
    public OverviewVo overview() {
        OverviewVo vo = new OverviewVo();
        Map<String, Object> totals = jdbcTemplate.queryForMap(
                "SELECT COUNT(*) AS c, COALESCE(SUM(size),0) AS s FROM t_file_meta WHERE deleted=0");
        vo.setFileCount(totals.get("c") == null ? 0 : ((Number) totals.get("c")).longValue());
        vo.setTotalSize(totals.get("s") == null ? 0 : ((Number) totals.get("s")).longValue());
        vo.setSystemCount(authorizedSystemMapper.selectCount(null));
        vo.setRequestLogCount(requestLogMapper.selectCount(null));

        String today = LocalDate.now().format(DAY_FMT);
        Long todayCnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM t_file_meta WHERE deleted=0 AND create_time >= ?", Long.class, today + " 00:00:00");
        vo.setTodayUploadCount(todayCnt == null ? 0 : todayCnt);

        List<OverviewVo.StatItem> bySystem = new ArrayList<>();
        jdbcTemplate.query(
                "SELECT COALESCE(sys_id,'unknown') AS n, COUNT(*) AS c, COALESCE(SUM(size),0) AS s " +
                        "FROM t_file_meta WHERE deleted=0 GROUP BY sys_id ORDER BY c DESC",
                (RowCallbackHandler) rs -> bySystem.add(new OverviewVo.StatItem(rs.getString("n"), rs.getLong("c"), rs.getLong("s"))));
        vo.setBySystem(bySystem);

        List<OverviewVo.StatItem> byType = new ArrayList<>();
        jdbcTemplate.query(
                "SELECT COALESCE(NULLIF(type,''),'unknown') AS n, COUNT(*) AS c " +
                        "FROM t_file_meta WHERE deleted=0 GROUP BY type ORDER BY c DESC LIMIT 10",
                (RowCallbackHandler) rs -> byType.add(new OverviewVo.StatItem(rs.getString("n"), rs.getLong("c"))));
        vo.setByType(byType);

        Map<String, Long> dayMap = new LinkedHashMap<>();
        for (int i = 13; i >= 0; i--) {
            dayMap.put(LocalDate.now().minusDays(i).format(DAY_FMT), 0L);
        }
        jdbcTemplate.query(
                "SELECT DATE_FORMAT(create_time,'%Y-%m-%d') AS d, COUNT(*) AS c FROM t_file_meta " +
                        "WHERE deleted=0 AND create_time >= ? GROUP BY d",
                (RowCallbackHandler) rs -> {
                    String d = rs.getString("d");
                    if (d != null && dayMap.containsKey(d)) dayMap.put(d, rs.getLong("c"));
                },
                LocalDate.now().minusDays(13).format(DAY_FMT) + " 00:00:00");
        List<OverviewVo.StatItem> trend = new ArrayList<>();
        dayMap.forEach((k, v) -> trend.add(new OverviewVo.StatItem(k, v)));
        vo.setDailyTrend(trend);

        vo.setBasePath(properties.getBasePath());
        vo.setBaseUrl(properties.getBaseUrl());
        vo.setWriteStrategy(properties.getWriteStrategy());
        vo.setExcludePath(excludePath);
        return vo;
    }

    @Override
    public PageResult<AdminFileVo> listFiles(int page, int size, String keyword, String sysId,
                                             String startDate, String endDate) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        LambdaQueryWrapper<FileMetaEntity> qw = new LambdaQueryWrapper<>();
        qw.eq(FileMetaEntity::getDeleted, 0);
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            qw.and(w -> w.like(FileMetaEntity::getName, kw)
                    .or().like(FileMetaEntity::getFileId, kw)
                    .or().like(FileMetaEntity::getPath, kw)
                    .or().like(FileMetaEntity::getMd5, kw));
        }
        if (StringUtils.hasText(sysId)) qw.eq(FileMetaEntity::getSysId, sysId.trim());
        applyDateRange(qw, FileMetaEntity::getCreateTime, startDate, endDate);
        qw.orderByDesc(FileMetaEntity::getId);

        long total = fileMetaMapper.selectCount(qw);
        qw.last("LIMIT " + ((p - 1) * s) + ", " + s);
        return new PageResult<>(toVoList(fileMetaMapper.selectList(qw)), total, p, s);
    }

    private List<AdminFileVo> toVoList(List<FileMetaEntity> rows) {
        String urlPrefix = normalizeBaseUrl(properties.getBaseUrl());
        List<AdminFileVo> records = new ArrayList<>();
        for (FileMetaEntity e : rows) {
            AdminFileVo vo = new AdminFileVo();
            vo.setId(e.getId());
            vo.setFileId(e.getFileId());
            vo.setName(e.getName());
            vo.setSize(e.getSize());
            vo.setType(e.getType());
            vo.setMd5(e.getMd5());
            vo.setOther(e.getOther());
            vo.setPath(e.getPath());
            vo.setSysId(e.getSysId());
            vo.setCreateTime(e.getCreateTime());
            try {
                vo.setExists(StringUtils.hasText(e.getPath())
                        && Files.exists(Paths.get(properties.getBasePath(), e.getPath())));
            } catch (Exception ex) {
                vo.setExists(false);
            }
            vo.setPreviewUrl(urlPrefix + "preview/" + e.getFileId());
            vo.setDownloadUrl(urlPrefix + "download/" + e.getFileId());
            records.add(vo);
        }
        return records;
    }

    @Override
    public BaseResponse<DeleteResp> deleteFile(String fileId) {
        return storageService.delete(fileId);
    }

    @Override
    public PageResult<AdminFileVo> listRecycle(int page, int size, String keyword) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        LambdaQueryWrapper<FileMetaEntity> qw = new LambdaQueryWrapper<>();
        qw.eq(FileMetaEntity::getDeleted, 1);
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            qw.and(w -> w.like(FileMetaEntity::getName, kw)
                    .or().like(FileMetaEntity::getFileId, kw));
        }
        qw.orderByDesc(FileMetaEntity::getDeleteTime);
        long total = fileMetaMapper.selectCount(qw);
        qw.last("LIMIT " + ((p - 1) * s) + ", " + s);
        return new PageResult<>(toVoList(fileMetaMapper.selectList(qw)), total, p, s);
    }

    @Override
    public void restoreFile(String fileId) {
        FileMetaEntity meta = fileMetaMapper.selectOne(new LambdaQueryWrapper<FileMetaEntity>()
                .eq(FileMetaEntity::getFileId, fileId)
                .eq(FileMetaEntity::getDeleted, 1).last("LIMIT 1"));
        if (meta == null) throw new IllegalArgumentException("回收站中未找到文件: " + fileId);
        meta.setDeleted(0);
        meta.setDeleteTime(null);
        fileMetaMapper.updateById(meta);
    }

    @Override
    public void purgeFile(String fileId) {
        FileMetaEntity meta = fileMetaMapper.selectOne(new LambdaQueryWrapper<FileMetaEntity>()
                .eq(FileMetaEntity::getFileId, fileId).last("LIMIT 1"));
        if (meta == null) throw new IllegalArgumentException("文件不存在: " + fileId);
        deleteDiskFile(meta.getPath());
        fileMetaMapper.deleteById(meta.getId());
        // 清理缩略图缓存
        deleteThumbCache(fileId);
        log.info("purge file success, fileId={}", fileId);
    }

    @Override
    public int emptyRecycle() {
        List<FileMetaEntity> rows = fileMetaMapper.selectList(
                new LambdaQueryWrapper<FileMetaEntity>().eq(FileMetaEntity::getDeleted, 1));
        for (FileMetaEntity e : rows) {
            deleteDiskFile(e.getPath());
            deleteThumbCache(e.getFileId());
        }
        if (!rows.isEmpty()) {
            fileMetaMapper.delete(new LambdaQueryWrapper<FileMetaEntity>().eq(FileMetaEntity::getDeleted, 1));
        }
        return rows.size();
    }

    @Override
    public InspectVo inspect() {
        InspectVo vo = new InspectVo();
        String base = properties.getBasePath();
        vo.setBasePath(base);

        List<FileMetaEntity> all = fileMetaMapper.selectList(null);
        Set<String> dbPaths = new HashSet<>();
        List<String> missing = new ArrayList<>();
        long recycleCount = 0;
        for (FileMetaEntity e : all) {
            if (StringUtils.hasText(e.getPath())) dbPaths.add(e.getPath());
            if (e.getDeleted() != null && e.getDeleted() == 1) {
                recycleCount++;
            } else {
                boolean exists = false;
                try {
                    exists = StringUtils.hasText(e.getPath())
                            && Files.exists(Paths.get(base, e.getPath()));
                } catch (Exception ignore) {
                }
                if (!exists) missing.add(e.getPath());
            }
        }
        vo.setDbFileCount(all.size() - recycleCount);
        vo.setRecycleCount(recycleCount);
        vo.setMissingCount(missing.size());
        vo.setMissingOnDisk(missing.subList(0, Math.min(missing.size(), INSPECT_SAMPLE_LIMIT)));

        List<String> orphans = new ArrayList<>();
        long diskCount = 0;
        Path root = Paths.get(base);
        if (Files.exists(root)) {
            try (Stream<Path> stream = Files.walk(root)) {
                for (Path p : (Iterable<Path>) stream.filter(Files::isRegularFile)::iterator) {
                    String rel = root.relativize(p).toString().replace('\\', '/');
                    if (rel.startsWith(".upload_tmp/") || rel.startsWith(".thumb/")) continue;
                    diskCount++;
                    if (!dbPaths.contains(rel)) orphans.add(rel);
                }
            } catch (IOException e) {
                log.error("inspect walk error, root={}", root, e);
            }
        }
        vo.setDiskFileCount(diskCount);
        vo.setOrphanCount(orphans.size());
        vo.setOrphanOnDisk(orphans.subList(0, Math.min(orphans.size(), INSPECT_SAMPLE_LIMIT)));
        return vo;
    }

    @Override
    public List<QuotaVo> listQuotas() {
        // 所有 sysId：配额表 ∪ 文件表
        Set<String> sysIds = new HashSet<>();
        for (SystemQuotaEntity q : quotaMapper.selectList(null)) {
            if (StringUtils.hasText(q.getSysId())) sysIds.add(q.getSysId());
        }
        jdbcTemplate.query("SELECT DISTINCT sys_id FROM t_file_meta WHERE deleted=0 AND sys_id IS NOT NULL",
                (RowCallbackHandler) rs -> sysIds.add(rs.getString(1)));

        List<QuotaVo> result = new ArrayList<>();
        for (String sysId : sysIds) {
            QuotaVo vo = new QuotaVo();
            vo.setSysId(sysId);
            Map<String, Object> used = jdbcTemplate.queryForMap(
                    "SELECT COUNT(*) AS c, COALESCE(SUM(size),0) AS s FROM t_file_meta WHERE sys_id=? AND deleted=0",
                    sysId);
            vo.setFileCount(used.get("c") == null ? 0 : ((Number) used.get("c")).longValue());
            vo.setTotalSize(used.get("s") == null ? 0 : ((Number) used.get("s")).longValue());
            SystemQuotaEntity q = quotaMapper.selectOne(new LambdaQueryWrapper<SystemQuotaEntity>()
                    .eq(SystemQuotaEntity::getSysId, sysId).last("LIMIT 1"));
            if (q != null) {
                vo.setMaxSize(q.getMaxSize() == null ? 0 : q.getMaxSize());
                vo.setMaxFiles(q.getMaxFiles() == null ? 0 : q.getMaxFiles());
                vo.setEnabled(q.getEnabled() != null && q.getEnabled() == 1);
            }
            result.add(vo);
        }
        result.sort((a, b) -> String.valueOf(a.getSysId()).compareTo(String.valueOf(b.getSysId())));
        return result;
    }

    @Override
    public void saveQuota(String sysId, long maxSize, int maxFiles, boolean enabled) {
        if (!StringUtils.hasText(sysId)) throw new IllegalArgumentException("sysId 不能为空");
        SystemQuotaEntity q = quotaMapper.selectOne(new LambdaQueryWrapper<SystemQuotaEntity>()
                .eq(SystemQuotaEntity::getSysId, sysId.trim()).last("LIMIT 1"));
        if (q == null) {
            q = new SystemQuotaEntity();
            q.setSysId(sysId.trim());
            q.setCreateTime(LocalDateTime.now());
        }
        q.setMaxSize(maxSize);
        q.setMaxFiles(maxFiles);
        q.setEnabled(enabled ? 1 : 0);
        q.setUpdateTime(LocalDateTime.now());
        if (q.getId() == null) quotaMapper.insert(q);
        else quotaMapper.updateById(q);
    }

    @Override
    public void deleteQuota(String sysId) {
        quotaMapper.delete(new LambdaQueryWrapper<SystemQuotaEntity>().eq(SystemQuotaEntity::getSysId, sysId));
    }

    private void deleteDiskFile(String relativePath) {
        if (!StringUtils.hasText(relativePath)) return;
        try {
            Files.deleteIfExists(Paths.get(properties.getBasePath(), relativePath));
        } catch (IOException e) {
            log.warn("delete disk file error, path={}", relativePath, e);
        }
    }

    private void deleteThumbCache(String fileId) {
        Path dir = Paths.get(properties.getBasePath(), ".thumb");
        if (!Files.exists(dir)) return;
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> p.getFileName().toString().startsWith(fileId + "_"))
                    .forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (IOException ignore) { }
                    });
        } catch (IOException ignore) {
        }
    }

    @Override
    public List<AuthorizedSystemEntity> listSystems() {
        return authorizedSystemMapper.selectList(
                new LambdaQueryWrapper<AuthorizedSystemEntity>().orderByAsc(AuthorizedSystemEntity::getId));
    }

    @Override
    public void createSystem(AdminSystemDto dto) {
        if (!StringUtils.hasText(dto.getSystemId()) || !StringUtils.hasText(dto.getAuthToken())) {
            throw new IllegalArgumentException("systemId 与 authToken 不能为空");
        }
        Long exists = authorizedSystemMapper.selectCount(
                new LambdaQueryWrapper<AuthorizedSystemEntity>()
                        .eq(AuthorizedSystemEntity::getSystemId, dto.getSystemId().trim()));
        if (exists != null && exists > 0) {
            throw new IllegalArgumentException("systemId 已存在: " + dto.getSystemId());
        }
        LocalDateTime now = LocalDateTime.now();
        AuthorizedSystemEntity entity = new AuthorizedSystemEntity();
        entity.setSystemId(dto.getSystemId().trim());
        entity.setSystemName(dto.getSystemName());
        entity.setAuthToken(dto.getAuthToken().trim());
        entity.setStatus(StringUtils.hasText(dto.getStatus()) ? dto.getStatus().trim() : "A");
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        entity.setAuthExpireTime(dto.getAuthExpireTime() != null
                ? dto.getAuthExpireTime() : now.plusYears(10));
        authorizedSystemMapper.insert(entity);
    }

    @Override
    public void updateSystem(Long id, AdminSystemDto dto) {
        AuthorizedSystemEntity entity = authorizedSystemMapper.selectById(id);
        if (entity == null) throw new IllegalArgumentException("授权系统不存在: " + id);
        if (StringUtils.hasText(dto.getSystemName())) entity.setSystemName(dto.getSystemName());
        if (StringUtils.hasText(dto.getAuthToken())) entity.setAuthToken(dto.getAuthToken().trim());
        if (StringUtils.hasText(dto.getStatus())) entity.setStatus(dto.getStatus().trim());
        if (dto.getAuthExpireTime() != null) entity.setAuthExpireTime(dto.getAuthExpireTime());
        entity.setUpdateTime(LocalDateTime.now());
        authorizedSystemMapper.updateById(entity);
    }

    @Override
    public void deleteSystem(Long id) {
        authorizedSystemMapper.deleteById(id);
    }

    @Override
    public PageResult<RequestLogEntity> listLogs(int page, int size, String reqSysId, String reqPath,
                                                 String startDate, String endDate) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        LambdaQueryWrapper<RequestLogEntity> qw = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(reqSysId)) qw.eq(RequestLogEntity::getReqSysId, reqSysId.trim());
        if (StringUtils.hasText(reqPath)) qw.like(RequestLogEntity::getReqPath, reqPath.trim());
        applyDateRange(qw, RequestLogEntity::getCreateTime, startDate, endDate);
        qw.orderByDesc(RequestLogEntity::getId);
        long total = requestLogMapper.selectCount(qw);
        qw.last("LIMIT " + ((p - 1) * s) + ", " + s);
        return new PageResult<>(requestLogMapper.selectList(qw), total, p, s);
    }

    private <T> void applyDateRange(LambdaQueryWrapper<T> qw, SFunction<T, LocalDateTime> timeGetter,
                                    String startDate, String endDate) {
        if (StringUtils.hasText(startDate)) {
            try {
                LocalDateTime from = LocalDate.parse(startDate.trim(), DAY_FMT).atStartOfDay();
                qw.ge(timeGetter, from);
            } catch (Exception ignored) {
            }
        }
        if (StringUtils.hasText(endDate)) {
            try {
                LocalDateTime to = LocalDate.parse(endDate.trim(), DAY_FMT).atTime(LocalTime.MAX);
                qw.le(timeGetter, to);
            } catch (Exception ignored) {
            }
        }
    }

    private String normalizeBaseUrl(String baseUrl) {
        if (!StringUtils.hasText(baseUrl)) return "";
        return baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
    }
}
