-- ============================================================
-- mingyang-file-storage v2 升级脚本（功能 2/4/5/6）
-- 目标库：file_storage_test（dev），生产同结构执行即可
-- 策略：全部为「加字段 / 加索引 / 建新表」，存量数据零迁移
--       t_file_meta.deleted 默认 0，旧文件保持可见
-- 兼容：可重复执行（幂等）
-- ============================================================

DELIMITER $$

DROP PROCEDURE IF EXISTS `sp_file_storage_upgrade_v2`$$
CREATE PROCEDURE `sp_file_storage_upgrade_v2`()
BEGIN
    -- 1) t_file_meta 增加软删除相关列与 md5/查询索引
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_file_meta' AND COLUMN_NAME = 'deleted') THEN
        ALTER TABLE `t_file_meta`
            ADD COLUMN `deleted` tinyint(1) NOT NULL DEFAULT 0 COMMENT '软删除标记：0-正常 1-回收站';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_file_meta' AND COLUMN_NAME = 'delete_time') THEN
        ALTER TABLE `t_file_meta`
            ADD COLUMN `delete_time` datetime DEFAULT NULL COMMENT '软删除时间';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_file_meta' AND INDEX_NAME = 'idx_md5') THEN
        ALTER TABLE `t_file_meta` ADD KEY `idx_md5` (`md5`) USING BTREE;
    END IF;

    IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_file_meta' AND INDEX_NAME = 'idx_sys_deleted') THEN
        ALTER TABLE `t_file_meta` ADD KEY `idx_sys_deleted` (`sys_id`, `deleted`) USING BTREE;
    END IF;

    -- 2) 分片上传会话表
    CREATE TABLE IF NOT EXISTS `t_upload_session` (
        `id` bigint(20) NOT NULL AUTO_INCREMENT COMMENT 'pk',
        `session_id` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '上传会话ID(UUID)',
        `file_name` varchar(255) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '原始文件名',
        `file_size` bigint(20) DEFAULT NULL COMMENT '文件总大小',
        `chunk_size` bigint(20) DEFAULT NULL COMMENT '分片大小',
        `total_chunks` int(11) DEFAULT NULL COMMENT '总分片数',
        `md5` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '整文件MD5(秒传校验用)',
        `status` varchar(16) COLLATE utf8mb4_bin NOT NULL DEFAULT 'UPLOADING' COMMENT 'UPLOADING/DONE/ABORTED',
        `file_id` varchar(35) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '合并成功后生成的fileId',
        `sys_id` varchar(35) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属系统',
        `create_time` datetime NOT NULL COMMENT '创建时间',
        `update_time` datetime DEFAULT NULL COMMENT '更新时间',
        PRIMARY KEY (`id`) USING BTREE,
        UNIQUE KEY `uk_session_id` (`session_id`) USING BTREE,
        KEY `idx_status_ct` (`status`, `create_time`) USING BTREE
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

    -- 3) 分片上传已上传分片记录表（唯一约束避免并发丢失更新）
    CREATE TABLE IF NOT EXISTS `t_upload_chunk` (
        `id` bigint(20) NOT NULL AUTO_INCREMENT COMMENT 'pk',
        `session_id` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '上传会话ID',
        `chunk_index` int(11) NOT NULL COMMENT '分片序号(0-based)',
        `chunk_size` bigint(20) DEFAULT NULL COMMENT '分片大小',
        `create_time` datetime NOT NULL COMMENT '上传时间',
        PRIMARY KEY (`id`) USING BTREE,
        UNIQUE KEY `uk_session_chunk` (`session_id`, `chunk_index`) USING BTREE
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

    -- 4) 系统容量配额表（0 表示不限制）
    CREATE TABLE IF NOT EXISTS `t_system_quota` (
        `id` bigint(20) NOT NULL AUTO_INCREMENT COMMENT 'pk',
        `sys_id` varchar(35) COLLATE utf8mb4_bin NOT NULL COMMENT '系统ID',
        `max_size` bigint(20) NOT NULL DEFAULT 0 COMMENT '最大容量(字节)，0不限',
        `max_files` int(11) NOT NULL DEFAULT 0 COMMENT '最大文件数，0不限',
        `enabled` tinyint(1) NOT NULL DEFAULT 1 COMMENT '是否启用配额',
        `create_time` datetime NOT NULL COMMENT '创建时间',
        `update_time` datetime DEFAULT NULL COMMENT '更新时间',
        PRIMARY KEY (`id`) USING BTREE,
        UNIQUE KEY `uk_sys_id` (`sys_id`) USING BTREE
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;
END$$

DELIMITER ;

CALL sp_file_storage_upgrade_v2();
DROP PROCEDURE IF EXISTS `sp_file_storage_upgrade_v2`;
