package top.yms.storage.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import top.yms.storage.config.StorageProperties;
import top.yms.storage.entity.AuthorizedSystemEntity;
import top.yms.storage.entity.BaseResponse;
import top.yms.storage.entity.DeleteResp;
import top.yms.storage.entity.FileMetaEntity;
import top.yms.storage.entity.RequestLogEntity;
import top.yms.storage.entity.admin.AdminFileVo;
import top.yms.storage.entity.admin.AdminSystemDto;
import top.yms.storage.entity.admin.OverviewVo;
import top.yms.storage.entity.admin.PageResult;
import top.yms.storage.mapper.AuthorizedSystemMapper;
import top.yms.storage.mapper.FileMetaMapper;
import top.yms.storage.mapper.RequestLogMapper;
import top.yms.storage.service.AdminService;
import top.yms.storage.service.StorageService;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AdminServiceImpl implements AdminService {

    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final JdbcTemplate jdbcTemplate;
    private final FileMetaMapper fileMetaMapper;
    private final AuthorizedSystemMapper authorizedSystemMapper;
    private final RequestLogMapper requestLogMapper;
    private final StorageProperties properties;
    private final StorageService storageService;

    @Value("${filter.excludePath:}")
    private String excludePath;

    public AdminServiceImpl(JdbcTemplate jdbcTemplate, FileMetaMapper fileMetaMapper,
                            AuthorizedSystemMapper authorizedSystemMapper, RequestLogMapper requestLogMapper,
                            StorageProperties properties, StorageService storageService) {
        this.jdbcTemplate = jdbcTemplate;
        this.fileMetaMapper = fileMetaMapper;
        this.authorizedSystemMapper = authorizedSystemMapper;
        this.requestLogMapper = requestLogMapper;
        this.properties = properties;
        this.storageService = storageService;
    }

    @Override
    public OverviewVo overview() {
        OverviewVo vo = new OverviewVo();
        Map<String, Object> totals = jdbcTemplate.queryForMap(
                "SELECT COUNT(*) AS c, COALESCE(SUM(size),0) AS s FROM t_file_meta");
        vo.setFileCount(totals.get("c") == null ? 0 : ((Number) totals.get("c")).longValue());
        vo.setTotalSize(totals.get("s") == null ? 0 : ((Number) totals.get("s")).longValue());
        vo.setSystemCount(authorizedSystemMapper.selectCount(null));
        vo.setRequestLogCount(requestLogMapper.selectCount(null));

        String today = LocalDate.now().format(DAY_FMT);
        Long todayCnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM t_file_meta WHERE create_time >= ?", Long.class, today + " 00:00:00");
        vo.setTodayUploadCount(todayCnt == null ? 0 : todayCnt);

        List<OverviewVo.StatItem> bySystem = new ArrayList<>();
        jdbcTemplate.query(
                "SELECT COALESCE(sys_id,'unknown') AS n, COUNT(*) AS c, COALESCE(SUM(size),0) AS s " +
                        "FROM t_file_meta GROUP BY sys_id ORDER BY c DESC",
                rs -> {
                    bySystem.add(new OverviewVo.StatItem(rs.getString("n"), rs.getLong("c"), rs.getLong("s")));
                });
        vo.setBySystem(bySystem);

        List<OverviewVo.StatItem> byType = new ArrayList<>();
        jdbcTemplate.query(
                "SELECT COALESCE(NULLIF(type,''),'unknown') AS n, COUNT(*) AS c " +
                        "FROM t_file_meta GROUP BY type ORDER BY c DESC LIMIT 10",
                rs -> {
                    byType.add(new OverviewVo.StatItem(rs.getString("n"), rs.getLong("c")));
                });
        vo.setByType(byType);

        // 近 14 天上传趋势（补齐无上传的日期）
        Map<String, Long> dayMap = new LinkedHashMap<>();
        for (int i = 13; i >= 0; i--) {
            dayMap.put(LocalDate.now().minusDays(i).format(DAY_FMT), 0L);
        }
        jdbcTemplate.query(
                "SELECT DATE_FORMAT(create_time,'%Y-%m-%d') AS d, COUNT(*) AS c FROM t_file_meta " +
                        "WHERE create_time >= ? GROUP BY d",
                rs -> {
                    String d = rs.getString("d");
                    if (d != null && dayMap.containsKey(d)) {
                        dayMap.put(d, rs.getLong("c"));
                    }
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
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            qw.and(w -> w.like(FileMetaEntity::getName, kw)
                    .or().like(FileMetaEntity::getFileId, kw)
                    .or().like(FileMetaEntity::getPath, kw)
                    .or().like(FileMetaEntity::getMd5, kw));
        }
        if (StringUtils.hasText(sysId)) {
            qw.eq(FileMetaEntity::getSysId, sysId.trim());
        }
        applyDateRange(qw, FileMetaEntity::getCreateTime, startDate, endDate);
        qw.orderByDesc(FileMetaEntity::getId);

        long total = fileMetaMapper.selectCount(qw);
        qw.last("LIMIT " + ((p - 1) * s) + ", " + s);
        List<FileMetaEntity> rows = fileMetaMapper.selectList(qw);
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
        return new PageResult<>(records, total, p, s);
    }

    @Override
    public BaseResponse<DeleteResp> deleteFile(String fileId) {
        return storageService.delete(fileId);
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
        if (entity == null) {
            throw new IllegalArgumentException("授权系统不存在: " + id);
        }
        if (StringUtils.hasText(dto.getSystemName())) {
            entity.setSystemName(dto.getSystemName());
        }
        if (StringUtils.hasText(dto.getAuthToken())) {
            entity.setAuthToken(dto.getAuthToken().trim());
        }
        if (StringUtils.hasText(dto.getStatus())) {
            entity.setStatus(dto.getStatus().trim());
        }
        if (dto.getAuthExpireTime() != null) {
            entity.setAuthExpireTime(dto.getAuthExpireTime());
        }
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
        if (StringUtils.hasText(reqSysId)) {
            qw.eq(RequestLogEntity::getReqSysId, reqSysId.trim());
        }
        if (StringUtils.hasText(reqPath)) {
            qw.like(RequestLogEntity::getReqPath, reqPath.trim());
        }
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
        if (!StringUtils.hasText(baseUrl)) {
            return "";
        }
        return baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
    }
}
