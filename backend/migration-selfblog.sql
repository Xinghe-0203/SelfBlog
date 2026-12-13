-- Additive selfblog schema migration for an existing MySQL database.
-- Select the existing application database before running this file.
-- Safe to re-run; it does not drop, rebuild, or modify existing article tables/data.

CREATE TABLE IF NOT EXISTS `site_setting` (
    `setting_key` VARCHAR(100) NOT NULL,
    `setting_value` TEXT NOT NULL,
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`setting_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站点设置';

CREATE TABLE IF NOT EXISTS `visitor_event` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `visitor_hash` CHAR(64) NOT NULL,
    `ip_hash` CHAR(64) NOT NULL,
    `user_agent` VARCHAR(500) DEFAULT NULL,
    `page_path` VARCHAR(255) NOT NULL,
    `referrer` VARCHAR(500) DEFAULT NULL,
    `referrer_host` VARCHAR(255) DEFAULT NULL COMMENT '来源域名（去掉 www.；直接访问/站内跳转为 NULL）',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    INDEX `idx_visitor_event_time` (`create_time`),
    INDEX `idx_visitor_event_visitor_time` (`visitor_hash`, `create_time`),
    INDEX `idx_visitor_event_path_time` (`page_path`, `create_time`),
    INDEX `idx_visitor_event_host_time` (`referrer_host`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='匿名访客访问记录';

CREATE TABLE IF NOT EXISTS `anonymous_post_like` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `post_id` BIGINT NOT NULL,
    `visitor_hash` CHAR(64) NOT NULL,
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `is_deleted` TINYINT(1) DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_anon_like_post_visitor` (`post_id`, `visitor_hash`),
    INDEX `idx_anonymous_like_post` (`post_id`, `is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='访客匿名文章点赞';

CREATE TABLE IF NOT EXISTS `guest_comment` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `post_id` BIGINT NOT NULL,
    `visitor_hash` CHAR(64) NOT NULL,
    `nickname` VARCHAR(80) NOT NULL,
    `content` TEXT NOT NULL,
    `status` TINYINT DEFAULT 1,
    `parent_id` BIGINT DEFAULT NULL COMMENT '父评论ID；NULL=顶层留言，有值=对某条留言的回复',
    `is_author` TINYINT(1) DEFAULT 0 COMMENT '是否站长的回复：1=作者回复',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    INDEX `idx_guest_comment_post` (`post_id`, `status`, `create_time`),
    INDEX `idx_guest_comment_parent` (`parent_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='访客文章评论';

CREATE TABLE IF NOT EXISTS `photo_album` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `title` VARCHAR(160) NOT NULL,
    `description` VARCHAR(1000) DEFAULT NULL,
    `is_private` TINYINT(1) DEFAULT 0,
    `password_hash` VARCHAR(100) DEFAULT NULL,
    `cover_photo_id` BIGINT DEFAULT NULL,
    `sort_order` INT DEFAULT 0,
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `is_deleted` TINYINT(1) DEFAULT 0,
    PRIMARY KEY (`id`),
    INDEX `idx_photo_album_order` (`is_deleted`, `sort_order`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='照片相册';

CREATE TABLE IF NOT EXISTS `album_photo` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `album_id` BIGINT NOT NULL,
    `file_path` VARCHAR(500) NOT NULL,
    `mime_type` VARCHAR(80) NOT NULL,
    `caption` VARCHAR(500) DEFAULT NULL,
    `sort_order` INT DEFAULT 0,
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `is_deleted` TINYINT(1) DEFAULT 0,
    PRIMARY KEY (`id`),
    INDEX `idx_album_photo_order` (`album_id`, `is_deleted`, `sort_order`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='相册照片';

CREATE TABLE IF NOT EXISTS `post_seo` (
    `post_id` BIGINT NOT NULL,
    `seo_title` VARCHAR(200) DEFAULT NULL,
    `seo_description` VARCHAR(400) DEFAULT NULL,
    `seo_keywords` VARCHAR(300) DEFAULT NULL,
    `og_image_url` VARCHAR(500) DEFAULT NULL,
    `source` VARCHAR(20) NOT NULL DEFAULT 'manual',
    `generated_at` DATETIME DEFAULT NULL,
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`post_id`),
    INDEX `idx_post_seo_generated_at` (`generated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文章 SEO 元数据';

-- 回收站快照：文章软删除时会清零五个计数并软删关联行，这里记下删除瞬间的原值，恢复时原样放回。
CREATE TABLE IF NOT EXISTS `post_trash_meta` (
    `post_id` BIGINT NOT NULL,
    `deleted_by` BIGINT DEFAULT NULL,
    `deleted_at` DATETIME NOT NULL,
    `view_count` BIGINT DEFAULT 0,
    `like_count` INT DEFAULT 0,
    `comment_count` INT DEFAULT 0,
    `collect_count` INT DEFAULT 0,
    `share_count` INT DEFAULT 0,
    `topic_ids` JSON DEFAULT NULL,
    `tag_ids` VARCHAR(4000) DEFAULT NULL,
    `comment_ids` LONGTEXT,
    `like_ids` LONGTEXT,
    `collect_ids` LONGTEXT,
    PRIMARY KEY (`post_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='回收站快照';

-- 修订历史：每次保存文章前，把「改之前的样子」存一份（每篇文章只保留最近若干条）。
CREATE TABLE IF NOT EXISTS `post_revision` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `post_id` BIGINT NOT NULL,
    `revision_no` INT NOT NULL,
    `title` VARCHAR(200) NOT NULL,
    `content` LONGTEXT NOT NULL,
    `summary` VARCHAR(500) DEFAULT NULL,
    `category` VARCHAR(50) DEFAULT NULL,
    `cover_url` VARCHAR(500) DEFAULT NULL,
    `topic_ids` JSON DEFAULT NULL,
    `tag_ids` VARCHAR(4000) DEFAULT NULL,
    `content_hash` CHAR(64) NOT NULL,
    `char_count` INT DEFAULT 0,
    `created_by` BIGINT DEFAULT NULL,
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_post_revision_no` (`post_id`, `revision_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文章修订历史';

-- Adding a column to an existing table (e.g. blog_post.pinned_at / scheduled_at) is NOT done here:
-- the application runs SchemaMigrator at startup and adds missing columns itself (schema_migration table).
