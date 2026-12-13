<template>
  <div class="post-edit-page">
    <button class="back-btn glass" @click="router.back()">
      <svg
        width="16"
        height="16"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
      >
        <polyline points="15 18 9 12 15 6" />
      </svg>
      返回
    </button>

    <div v-if="isLoading" class="loading-state glass">
      <div class="loading-spinner"></div>
      <p>加载中...</p>
    </div>

    <div v-else class="edit-container">
      <!-- 编辑器头部 -->
      <div class="editor-header glass">
        <div class="header-top">
          <input
            v-model="form.title"
            type="text"
            class="title-input"
            placeholder="请输入文章标题..."
            maxlength="200"
          />
          <div class="header-actions">
            <span class="save-status" :class="saveStatus">
              <svg
                v-if="saveStatus === 'saving'"
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
                class="spin"
              >
                <path d="M21 12a9 9 0 1 1-6.219-8.56" />
              </svg>
              <svg
                v-else-if="saveStatus === 'saved'"
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
              >
                <polyline points="20 6 9 17 4 12" />
              </svg>
              {{ saveStatusText }}
            </span>
            <button
              class="btn btn-ghost btn-sm"
              @click="saveDraft()"
              :disabled="saving || publishing || (!form.title && !form.content)"
            >
              <svg
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
              >
                <path d="M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11l5 5v11a2 2 0 0 1-2 2z" />
                <polyline points="17 21 17 13 7 13 7 21" />
                <polyline points="7 3 7 8 15 8" />
              </svg>
              保存草稿
            </button>
            <button class="btn btn-secondary btn-sm" @click="togglePreview">
              <svg
                v-if="!showPreview"
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
              >
                <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
                <circle cx="12" cy="12" r="3" />
              </svg>
              <svg
                v-else
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
              >
                <path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7" />
                <path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z" />
              </svg>
              {{ showPreview ? '编辑' : '预览' }}
            </button>
            <button
              class="btn btn-primary btn-sm"
              @click="publishPost"
              :disabled="publishing || saving || !form.title.trim() || !form.content.trim()"
            >
              <svg
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
              >
                <line x1="22" y1="2" x2="11" y2="13" />
                <polygon points="22 2 15 22 11 13 2 9 22 2" />
              </svg>
              {{ publishing ? '发布中...' : '发布' }}
            </button>
          </div>
        </div>
        <div class="header-meta">
          <span class="meta-item">
            <svg
              width="12"
              height="12"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <path d="M4 7V4h16v3" />
              <path d="M9 20h6" />
              <path d="M12 4v16" />
            </svg>
            字数：{{ wordCount }}
          </span>
          <span class="meta-sep">·</span>
          <span class="meta-item">
            <svg
              width="12"
              height="12"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <circle cx="12" cy="12" r="10" />
              <polyline points="12 6 12 12 16 14" />
            </svg>
            预计阅读：{{ readingTime }}分钟
          </span>
          <span v-if="form.category" class="meta-item meta-category">
            <svg
              width="12"
              height="12"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <path
                d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"
              />
            </svg>
            分类：{{ categoryLabel(form.category) }}
          </span>
          <span v-if="route.params.id && postInfo.createTime" class="meta-item meta-time">
            <svg
              width="12"
              height="12"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <rect x="3" y="4" width="18" height="18" rx="2" ry="2" />
              <line x1="16" y1="2" x2="16" y2="6" />
              <line x1="8" y1="2" x2="8" y2="6" />
              <line x1="3" y1="10" x2="21" y2="10" />
            </svg>
            创建于 {{ formatDate(postInfo.createTime) }}
          </span>
        </div>
      </div>

      <!-- 编辑器主体 -->
      <div class="editor-main-wrapper">
        <div class="editor-body glass">
          <!-- 工具栏 -->
          <div class="toolbar" v-if="!showPreview">
            <div class="toolbar-group">
              <button
                class="tool-btn"
                title="撤销 (Ctrl+Z)"
                @click="undoAction"
                :disabled="!canUndo"
              >
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <polyline points="9 14 4 9 9 4" />
                  <path d="M20 20v-7a4 4 0 0 0-4-4H4" />
                </svg>
              </button>
              <button
                class="tool-btn"
                title="重做 (Ctrl+Y)"
                @click="redoAction"
                :disabled="!canRedo"
              >
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <polyline points="15 14 20 9 15 4" />
                  <path d="M4 20v-7a4 4 0 0 0 4-4h12" />
                </svg>
              </button>
            </div>
            <span class="toolbar-divider"></span>
            <div class="toolbar-group">
              <select
                class="font-size-select"
                title="字号"
                @change="insertHeading(($event.target as HTMLSelectElement).value)"
                :value="currentHeading"
              >
                <option value="">正文</option>
                <option value="1">标题1</option>
                <option value="2">标题2</option>
                <option value="3">标题3</option>
                <option value="4">标题4</option>
              </select>
            </div>
            <span class="toolbar-divider"></span>
            <div class="toolbar-group">
              <button class="tool-btn" title="粗体 (Ctrl+B)" @click="insertMarkdown('**', '**')">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2.5"
                >
                  <path d="M6 4h8a4 4 0 0 1 4 4 4 4 0 0 1-4 4H6z" />
                  <path d="M6 12h9a4 4 0 0 1 4 4 4 4 0 0 1-4 4H6z" />
                </svg>
              </button>
              <button class="tool-btn" title="斜体 (Ctrl+I)" @click="insertMarkdown('*', '*')">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <line x1="19" y1="4" x2="10" y2="4" />
                  <line x1="14" y1="20" x2="5" y2="20" />
                  <line x1="15" y1="4" x2="9" y2="20" />
                </svg>
              </button>
              <button class="tool-btn" title="删除线" @click="insertMarkdown('~~', '~~')">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <path
                    d="M16 4H9a3 3 0 0 0-3 3v0a3 3 0 0 0 3 3h6a3 3 0 0 1 3 3v0a3 3 0 0 1-3 3H8"
                  />
                  <line x1="4" y1="12" x2="20" y2="12" />
                </svg>
              </button>
              <button class="tool-btn" title="高亮" @click="insertMarkdown('<mark>', '</mark>')">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <path d="M12 20h9" />
                  <path d="M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z" />
                </svg>
              </button>
            </div>
            <span class="toolbar-divider"></span>
            <div class="toolbar-group">
              <button class="tool-btn" title="行内代码" @click="insertCode">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <polyline points="16 18 22 12 16 6" />
                  <polyline points="8 6 2 12 8 18" />
                </svg>
              </button>
              <button class="tool-btn" title="代码块" @click="insertCodeBlock">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <rect x="3" y="3" width="18" height="18" rx="2" />
                  <polyline points="14 8 18 12 14 16" />
                  <polyline points="10 16 6 12 10 8" />
                </svg>
              </button>
            </div>
            <span class="toolbar-divider"></span>
            <div class="toolbar-group">
              <button class="tool-btn" title="引用" @click="insertMarkdown('> ', '')">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <path
                    d="M3 21c3 0 7-1 7-8V5c0-1.25-.756-2.017-2-2H4c-1.25 0-2 .75-2 1.972V11c0 1.25.75 2 2 2 1 0 1 0 1 1v1c0 1-1 2-2 2s-1 .008-1 1.031V21z"
                  />
                  <path
                    d="M15 21c3 0 7-1 7-8V5c0-1.25-.757-2.017-2-2h-4c-1.25 0-2 .75-2 1.972V11c0 1.25.75 2 2 2h.75c0 2.25.25 4-2.75 4v3z"
                  />
                </svg>
              </button>
            </div>
            <span class="toolbar-divider"></span>
            <div class="toolbar-group">
              <button class="tool-btn" title="无序列表" @click="insertMarkdown('- ', '')">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <line x1="9" y1="6" x2="20" y2="6" />
                  <line x1="9" y1="12" x2="20" y2="12" />
                  <line x1="9" y1="18" x2="20" y2="18" />
                  <circle cx="5" cy="6" r="1" fill="currentColor" />
                  <circle cx="5" cy="12" r="1" fill="currentColor" />
                  <circle cx="5" cy="18" r="1" fill="currentColor" />
                </svg>
              </button>
              <button class="tool-btn" title="有序列表" @click="insertMarkdown('1. ', '')">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <line x1="10" y1="6" x2="21" y2="6" />
                  <line x1="10" y1="12" x2="21" y2="12" />
                  <line x1="10" y1="18" x2="21" y2="18" />
                  <text x="3" y="8" font-size="7" fill="currentColor" stroke="none">1</text>
                  <text x="3" y="14" font-size="7" fill="currentColor" stroke="none">2</text>
                  <text x="3" y="20" font-size="7" fill="currentColor" stroke="none">3</text>
                </svg>
              </button>
              <button class="tool-btn" title="任务列表" @click="insertMarkdown('- [ ] ', '')">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <rect x="3" y="5" width="6" height="6" rx="1" />
                  <path d="M12 7h9" />
                  <rect x="3" y="13" width="6" height="6" rx="1" />
                  <path d="M12 15h9" />
                </svg>
              </button>
            </div>
            <span class="toolbar-divider"></span>
            <div class="toolbar-group">
              <button class="tool-btn" title="链接" @click="insertLink">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71" />
                  <path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" />
                </svg>
              </button>
              <button class="tool-btn" title="上传图片" @click="imageInput?.click()">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
                  <circle cx="8.5" cy="8.5" r="1.5" />
                  <polyline points="21 15 16 10 5 21" />
                </svg>
              </button>
              <button
                class="tool-btn"
                title="表格"
                @click="
                  insertMarkdown(
                    '\n| 列1 | 列2 | 列3 |\n| --- | --- | --- |\n| 内容 | 内容 | 内容 |\n',
                    ''
                  )
                "
              >
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <rect x="3" y="3" width="18" height="18" rx="2" />
                  <line x1="3" y1="9" x2="21" y2="9" />
                  <line x1="3" y1="15" x2="21" y2="15" />
                  <line x1="9" y1="3" x2="9" y2="21" />
                  <line x1="15" y1="3" x2="15" y2="21" />
                </svg>
              </button>
            </div>
            <span class="toolbar-divider"></span>
            <div class="toolbar-group">
              <button class="tool-btn" title="分割线" @click="insertMarkdown('\n---\n', '')">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <line x1="2" y1="12" x2="22" y2="12" />
                </svg>
              </button>
              <button class="tool-btn" title="清除格式" @click="clearFormat">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <path d="M17 14l2-2m0 0l2-2m0 0l-2-2m0 0l-2-2" />
                  <path d="M7 10l-2 2m0 0l-2 2m0 0l2 2m0 0l2 2" />
                  <path d="M12 2v20" />
                </svg>
              </button>
            </div>
            <input
              type="file"
              accept="image/jpeg,image/png,image/gif,image/webp"
              ref="imageInput"
              hidden
              @change="uploadContentImage"
            />
            <div v-if="uploadingImage" class="upload-progress">
              <div class="upload-progress-bar" :style="{ width: uploadProgress + '%' }"></div>
              <span class="upload-progress-text">上传中... {{ uploadProgress }}%</span>
            </div>
          </div>

          <!-- 编辑器/预览区 -->
          <div class="editor-content">
            <textarea
              v-if="!showPreview"
              v-model="form.content"
              class="content-input"
              placeholder="请输入文章内容（支持Markdown语法）..."
              @keydown.tab.prevent="insertTab"
              @keydown.ctrl.z.prevent="undoAction"
              @keydown.ctrl.y.prevent="redoAction"
              @keydown.ctrl.b.prevent="insertMarkdown('**', '**')"
              @keydown.ctrl.i.prevent="insertMarkdown('*', '*')"
              @keydown.ctrl.u.prevent="insertMarkdown('<u>', '</u>')"
              @keydown.shift.space.prevent="insertMarkdown('<mark>', '</mark>')"
              ref="contentTextarea"
              maxlength="300000"
            ></textarea>
            <div v-else class="editor-preview">
              <!-- 预览正文来自 renderMarkdown（DOMPurify 净化）与站内渲染链路，不是原始用户 HTML -->
              <!-- eslint-disable vue/no-v-html -->
              <div
                v-if="form.content"
                class="markdown-body"
                v-html="renderedContent"
                @click="onPreviewClick"
              ></div>
              <!-- eslint-enable vue/no-v-html -->
              <div v-else class="empty-preview">
                <svg
                  width="48"
                  height="48"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="1.5"
                >
                  <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                  <polyline points="14 2 14 8 20 8" />
                </svg>
                <span>暂无内容可预览</span>
              </div>
            </div>
          </div>
        </div>
      </div>

      <!-- 侧边栏 -->
      <div class="editor-sidebar">
        <!-- 发布设置：置顶 / 定时发布 / 历史版本 -->
        <div class="sidebar-section glass">
          <h3 class="sidebar-title">
            <svg
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <circle cx="12" cy="12" r="8.5" />
              <path d="M12 7.5V12l3 2" />
            </svg>
            发布设置
          </h3>
          <p class="publish-state">
            当前状态：<strong>{{ publishStateLabel }}</strong>
            <span v-if="currentScheduledAtText" class="publish-state-time">
              预定 {{ currentScheduledAtText }}
            </span>
          </p>
          <label v-if="userStore.isAdmin" class="setting-row">
            <input v-model="pinState" type="checkbox" data-action="toggle-pin" />
            <span>置顶这篇文章<small>「最新」列表里排在最前；只有管理员可改</small></span>
          </label>
          <div v-if="postStatus !== 1" class="form-group schedule-group">
            <label class="form-label" for="post-schedule-at">定时发布</label>
            <input
              id="post-schedule-at"
              v-model="scheduledAtText"
              type="datetime-local"
              class="form-input"
              data-action="schedule-input"
            />
            <button
              class="btn btn-secondary btn-sm"
              :disabled="publishing || saving"
              data-action="schedule"
              @click="schedulePublish"
            >
              {{ postStatus === 3 ? '改到新时间' : '定时发布' }}
            </button>
            <p class="char-hint">至少晚于当前时间 5 分钟；到点后由后台自动发布。</p>
          </div>
          <button
            v-if="postStatus === 3"
            class="btn btn-primary btn-sm"
            data-action="publish-now"
            @click="publishNowFromEditor"
          >
            立即发布
          </button>
          <button
            v-if="editingPostId"
            class="btn btn-ghost btn-sm"
            data-action="open-history"
            @click="openHistory"
          >
            历史版本
          </button>
        </div>

        <!-- 文章信息 -->
        <div class="sidebar-section glass">
          <h3 class="sidebar-title">
            <svg
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
              <polyline points="14 2 14 8 20 8" />
            </svg>
            文章信息
          </h3>
          <div class="form-group">
            <label class="form-label">摘要</label>
            <textarea
              v-model="form.summary"
              class="summary-input form-input"
              placeholder="文章摘要（选填，用于列表展示）"
              maxlength="500"
              rows="3"
            ></textarea>
            <span class="char-hint">{{ form.summary.length }}/500</span>
          </div>
        </div>

        <!-- 封面图 -->
        <div class="sidebar-section glass">
          <h3 class="sidebar-title">
            <svg
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
              <circle cx="8.5" cy="8.5" r="1.5" />
              <polyline points="21 15 16 10 5 21" />
            </svg>
            封面图
          </h3>
          <div class="cover-upload">
            <input
              type="file"
              accept="image/jpeg,image/png,image/gif,image/webp"
              @change="handleCoverUpload"
              ref="coverInput"
              hidden
            />
            <div v-if="form.coverImage" class="cover-preview">
              <img :src="form.coverImage" alt="封面图" />
              <button class="remove-cover" @click="removeCover">
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                >
                  <line x1="18" y1="6" x2="6" y2="18" />
                  <line x1="6" y1="6" x2="18" y2="18" />
                </svg>
              </button>
            </div>
            <button v-else class="upload-btn" @click="coverInput?.click()">
              <svg
                width="32"
                height="32"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.5"
              >
                <rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
                <circle cx="8.5" cy="8.5" r="1.5" />
                <polyline points="21 15 16 10 5 21" />
              </svg>
              <span>点击上传封面图</span>
              <span class="upload-hint">支持 JPG、PNG、GIF、WebP</span>
            </button>
          </div>
        </div>

        <!-- 分类 -->
        <div class="sidebar-section glass">
          <h3 class="sidebar-title">
            <svg
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <path
                d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"
              />
            </svg>
            分类
          </h3>
          <select v-model="form.category" class="form-input">
            <option value="">请选择分类</option>
            <option value="tech">技术</option>
            <option value="life">生活</option>
            <option value="study">学习</option>
            <option value="other">其他</option>
          </select>
        </div>

        <!-- 标签 -->
        <div class="sidebar-section glass">
          <h3 class="sidebar-title">
            <svg
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <path
                d="M20.59 13.41l-7.17 7.17a2 2 0 0 1-2.83 0L2 12V2h10l8.59 8.59a2 2 0 0 1 0 2.82z"
              />
              <line x1="7" y1="7" x2="7.01" y2="7" />
            </svg>
            标签
          </h3>
          <div class="tag-input-container">
            <div class="selected-tags">
              <span v-for="tag in selectedTags" :key="tag.id || tag.name" class="tag-badge">
                {{ tag.name }}
                <button class="remove-tag" @click="removeTag(tag)">
                  <svg
                    width="10"
                    height="10"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="3"
                  >
                    <line x1="18" y1="6" x2="6" y2="18" />
                    <line x1="6" y1="6" x2="18" y2="18" />
                  </svg>
                </button>
              </span>
            </div>
            <input
              v-model="tagInput"
              type="text"
              class="tag-input"
              placeholder="输入标签搜索..."
              @keyup.enter="addTag"
              @input="filterTags"
              maxlength="20"
            />
          </div>
          <div v-if="filteredTags.length" class="suggested-tags">
            <button
              v-for="tag in filteredTags"
              :key="tag.id"
              class="suggested-tag"
              @click="addSuggestedTag(tag)"
            >
              {{ tag.name }}
            </button>
          </div>
          <div
            v-if="tagInput.trim() && !allTags.find((t) => t.name === tagInput.trim())"
            class="no-tags"
          >
            <button class="btn btn-text btn-xs" @click="createTagAndAdd">
              创建「{{ tagInput }}」标签
            </button>
          </div>
        </div>

        <!-- SEO 元数据：只对已发布文章出现（新建时还没有 postId 可挂记录） -->
        <div v-if="editingPostId" class="sidebar-section glass">
          <h3 class="sidebar-title">
            <svg
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <circle cx="11" cy="11" r="7" />
              <path d="m16.5 16.5 4 4" />
            </svg>
            SEO 元数据
          </h3>
          <p class="seo-hint">
            前台优先用这里的值；留空则回落到文章标题与摘要。搜索标题建议 60 字以内、描述 120–160
            字，超出建议长度仍可保存，只是搜索结果里会被截断。
          </p>

          <div class="form-group">
            <label class="form-label" for="seo-title">搜索标题</label>
            <input
              id="seo-title"
              v-model="seoForm.seoTitle"
              class="form-input"
              type="text"
              maxlength="200"
              placeholder="留空则用文章标题"
            />
            <span class="char-hint" :data-over="seoForm.seoTitle.length > 60">
              {{ seoForm.seoTitle.length }}/60
            </span>
          </div>

          <div class="form-group">
            <label class="form-label" for="seo-description">搜索描述</label>
            <textarea
              id="seo-description"
              v-model="seoForm.seoDescription"
              class="form-input seo-textarea"
              maxlength="400"
              rows="3"
              placeholder="留空则用文章摘要"
            ></textarea>
            <span class="char-hint" :data-over="seoForm.seoDescription.length > 160">
              {{ seoForm.seoDescription.length }}/160
            </span>
          </div>

          <div class="form-group">
            <label class="form-label" for="seo-keywords">关键词</label>
            <input
              id="seo-keywords"
              v-model="seoForm.seoKeywords"
              class="form-input"
              type="text"
              maxlength="300"
              placeholder="逗号分隔，3–8 个"
            />
          </div>

          <div class="form-group">
            <label class="form-label" for="seo-og-image">分享图地址</label>
            <input
              id="seo-og-image"
              v-model="seoForm.ogImageUrl"
              class="form-input"
              type="text"
              maxlength="500"
              placeholder="留空则用封面图"
            />
          </div>

          <p v-if="seoInfo.error" class="seo-status" data-state="error">{{ seoInfo.error }}</p>
          <p v-else-if="seoInfo.notice" class="seo-status" data-state="ok">
            {{ seoInfo.notice }}
          </p>

          <div class="seo-actions">
            <button
              class="btn btn-ghost btn-sm"
              :disabled="seoInfo.busy"
              data-action="seo-generate"
              @click="generateSeo"
            >
              模型生成
            </button>
            <button
              class="btn btn-primary btn-sm"
              :disabled="seoInfo.busy || seoInfo.loading"
              data-action="seo-save"
              @click="saveSeo"
            >
              保存 SEO
            </button>
          </div>
        </div>

        <!--
          AI 写作辅助：模型结果**一律不落库**。
          摘要/标题由作者点选后才写进文章表单，最终仍走文章保存接口；
          标签只从既有标签池里挑，池外值后端已丢弃，这里再按名字匹配一次本地标签；
          选区改写只改正文里选中的片段、内链建议要点「插入」才写进正文，
          都只改本地表单，未保存前不落库。
        -->
        <div class="sidebar-section glass ai-writing">
          <h3 class="sidebar-title">
            <svg
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
            >
              <path d="m12 3 1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9z" />
            </svg>
            AI 写作
          </h3>
          <p class="seo-hint">
            模型只给候选，不会自动改你的文章：点选后才回填到上方表单，仍需自己保存。
          </p>

          <!-- 选区润色/续写/精简/翻译：只作用于选中的片段，不依赖 postId，新建草稿也能用 -->
          <div class="ai-inline">
            <div class="ai-writing-actions">
              <button
                class="btn btn-ghost btn-sm"
                :disabled="writing.busy !== ''"
                data-action="ai-polish"
                @click="runInlineWriting('polish')"
              >
                {{ writing.busy === 'polish' ? '润色中…' : '润色' }}
              </button>
              <button
                class="btn btn-ghost btn-sm"
                :disabled="writing.busy !== ''"
                data-action="ai-continue"
                @click="runInlineWriting('continue')"
              >
                {{ writing.busy === 'continue' ? '续写中…' : '续写' }}
              </button>
              <button
                class="btn btn-ghost btn-sm"
                :disabled="writing.busy !== ''"
                data-action="ai-shorten"
                @click="runInlineWriting('shorten')"
              >
                {{ writing.busy === 'shorten' ? '精简中…' : '精简' }}
              </button>
              <button
                class="btn btn-ghost btn-sm"
                :disabled="writing.busy !== ''"
                data-action="ai-translate"
                @click="runInlineWriting('translate')"
              >
                {{ writing.busy === 'translate' ? '翻译中…' : '翻译' }}
              </button>
            </div>
            <p class="ai-inline-hint">
              先在正文里选中一段文字（最多 3000
              字符）再点动作；润色/精简/翻译会替换选区，续写插入选区之后。
            </p>
          </div>

          <template v-if="editingPostId">
            <div class="ai-writing-actions">
              <button
                class="btn btn-ghost btn-sm"
                :disabled="writing.busy !== ''"
                data-action="ai-summary"
                @click="generateSummary"
              >
                {{ writing.busy === 'summary' ? '生成中…' : '生成摘要' }}
              </button>
              <button
                class="btn btn-ghost btn-sm"
                :disabled="writing.busy !== ''"
                data-action="ai-tags"
                @click="generateTags"
              >
                {{ writing.busy === 'tags' ? '生成中…' : '推荐标签' }}
              </button>
              <button
                class="btn btn-ghost btn-sm"
                :disabled="writing.busy !== ''"
                data-action="ai-titles"
                @click="generateTitles"
              >
                {{ writing.busy === 'titles' ? '生成中…' : '标题备选' }}
              </button>
            </div>
          </template>

          <p v-if="writing.error" class="seo-status" data-state="error">{{ writing.error }}</p>
          <p v-else-if="writing.notice" class="seo-status" data-state="ok">{{ writing.notice }}</p>

          <template v-if="editingPostId">
            <!-- 摘要候选：点「采用」才回填，避免模型结果覆盖作者已经写好的摘要 -->
            <div v-if="writing.summary" class="ai-candidate" data-candidate="summary">
              <p class="ai-candidate-text">{{ writing.summary }}</p>
              <div class="ai-candidate-actions">
                <button
                  class="btn btn-ghost btn-xs"
                  data-action="ai-summary-apply"
                  @click="applySummary"
                >
                  采用这段摘要
                </button>
                <button class="btn btn-text btn-xs" @click="writing.summary = ''">忽略</button>
              </div>
            </div>

            <!-- 标签候选：chip 多选，应用时只把选中的并进已选标签 -->
            <div v-if="writing.tags.length" class="ai-tags" data-candidate="tags">
              <button
                v-for="name in writing.tags"
                :key="name"
                class="ai-tag-chip"
                :data-selected="isTagCandidateSelected(name) ? 'true' : 'false'"
                @click="toggleTagCandidate(name)"
              >
                {{ name }}
              </button>
              <div class="ai-candidate-actions">
                <button
                  class="btn btn-ghost btn-xs"
                  :disabled="!selectedTagCandidates.length"
                  data-action="ai-tags-apply"
                  @click="applyTags"
                >
                  应用选中标签（{{ selectedTagCandidates.length }}）
                </button>
                <button class="btn btn-text btn-xs" @click="writing.tags = []">忽略</button>
              </div>
            </div>

            <!-- 标题候选：点一条直接填入标题输入框 -->
            <div v-if="writing.titles.length" class="ai-titles" data-candidate="titles">
              <button
                v-for="(candidate, index) in writing.titles"
                :key="index"
                class="ai-title-option"
                :data-action="`ai-title-apply-${index}`"
                @click="applyTitle(candidate)"
              >
                {{ candidate }}
              </button>
              <div class="ai-candidate-actions">
                <button class="btn btn-text btn-xs" @click="writing.titles = []">忽略</button>
              </div>
            </div>

            <!-- 内链建议：需要 postId，后端据此挑选其它已发布文章 -->
            <div class="ai-links">
              <button
                class="btn btn-ghost btn-sm"
                :disabled="writing.busy !== ''"
                data-action="ai-links"
                @click="generateLinks"
              >
                {{ writing.busy === 'links' ? '生成中…' : '生成内链建议' }}
              </button>
              <div v-if="writing.links.length" class="ai-link-list" data-candidate="links">
                <div
                  v-for="(suggestion, index) in writing.links"
                  :key="`${suggestion.targetPostId}-${index}`"
                  class="ai-link-item"
                >
                  <p class="ai-link-anchor">{{ suggestion.anchor }}</p>
                  <p class="ai-link-meta">{{ suggestion.targetTitle }}</p>
                  <p class="ai-link-reason">{{ suggestion.reason }}</p>
                  <button
                    class="btn btn-ghost btn-xs"
                    :disabled="suggestion.used"
                    :data-action="`ai-link-insert-${index}`"
                    @click="insertLinkSuggestion(index)"
                  >
                    {{ suggestion.used ? '已插入' : '插入' }}
                  </button>
                </div>
              </div>
            </div>
          </template>
        </div>
      </div>
    </div>
  </div>
  <!-- 修订历史抽屉：每次保存前自动留一份旧版本 -->
  <div v-if="showHistory" class="history-backdrop" @click.self="showHistory = false">
    <section
      class="history-panel glass"
      role="dialog"
      aria-modal="true"
      aria-labelledby="history-heading"
    >
      <header class="history-head">
        <h3 id="history-heading">历史版本</h3>
        <button
          type="button"
          class="btn btn-ghost btn-sm"
          data-action="close-history"
          @click="showHistory = false"
        >
          关闭
        </button>
      </header>
      <p class="history-hint">
        每次保存前自动留一份旧版本，最多保留最近 30
        条。恢复前会把当前内容也存成一条，恢复错了还能回来。
      </p>
      <p v-if="revisionsLoading" class="history-state">正在加载历史版本…</p>
      <p v-else-if="revisionsError" class="history-state history-state--error">
        {{ revisionsError }}
      </p>
      <p v-else-if="revisions.length === 0" class="history-state">
        还没有历史版本。第一次修改这篇文章时会留下当前内容。
      </p>
      <ul v-else class="history-list">
        <li v-for="revision in revisions" :key="revision.id" class="history-item">
          <div class="history-meta">
            <strong>v{{ revision.revisionNo }}</strong>
            <span>{{ formatDate(revision.createTime, 'YYYY-MM-DD HH:mm') }}</span>
            <span v-if="revision.charCount">{{ revision.charCount }} 字</span>
          </div>
          <p class="history-title">{{ revision.title }}</p>
          <div class="history-actions">
            <button
              type="button"
              class="btn btn-secondary btn-xs"
              :disabled="restoringRevisionId !== null"
              @click="restoreRevisionFromHistory(revision)"
            >
              {{ restoringRevisionId === revision.id ? '恢复中…' : '恢复此版本' }}
            </button>
            <button
              type="button"
              class="btn btn-ghost btn-xs"
              :disabled="restoringRevisionId !== null"
              @click="deleteRevisionFromHistory(revision)"
            >
              删除
            </button>
          </div>
        </li>
      </ul>
    </section>
  </div>
  <ConfirmDialog />
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch, onMounted, onUnmounted, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { postApi } from '../../api/post'
import { tagApi } from '../../api/tag'
import { mediaApi } from '../../api/media'
import { seoApi } from '../../api/seo'
import { llmApi } from '../../api/llm'
import { useLogger } from '../../utils/logger'
import { toast } from '../../utils/toast'
import { apiErrorMessage } from '../../utils/apiError'
import { useConfirm } from '../../composables/useConfirm'
import { useUserStore } from '../../stores/user'
import { formatDate } from '../../utils'
import { estimateReadMinutes } from '../../utils/reading'
import { renderMarkdown, isInternalMarkdownHref, looksLikeLinkTarget } from '../../utils/markdown'
import type { InlineWritingAction, LinkSuggestionVO } from '../../types/llm'
import type { PostRevision } from '../../types/post'

// 路由包装器已按文稿分配独立实例。异步操作只绑定本次打开的 ID，不追随新路由。
const route = useRoute()
const routePostId = Array.isArray(route.params.id) ? route.params.id[0] : route.params.id
const routeDraftId = route.query.draft
let disposed = false
const router = useRouter()
const logger = useLogger('PostEdit')
const { confirm, ConfirmDialog } = useConfirm()
const userStore = useUserStore()

const form = reactive({ title: '', content: '', summary: '', category: '', coverImage: '' })
const postInfo = reactive({ createTime: '', viewCount: 0, likeCount: 0 })
const showPreview = ref(false)
const saving = ref(false)
const publishing = ref(false)
const confirmingPublication = ref(false)
const tagInput = ref('')
/** 编辑器里的标签轻量形状：可能只有名字（新建未落库），也可能带 id */
type TagLike = { id?: number; name: string; unresolved?: boolean }
const selectedTags = ref<TagLike[]>([])
const allTags = ref<TagLike[]>([])
const filteredTags = ref<TagLike[]>([])
const currentDraftId = ref<number | null>(null)
const contentTextarea = ref<HTMLTextAreaElement | null>(null)
const imageInput = ref<HTMLInputElement | null>(null)
const coverInput = ref<HTMLInputElement | null>(null)
const recentlySaved = ref(false)
const uploadingImage = ref(false)
const uploadProgress = ref(0)
const isLoading = ref(false)
/**
 * 是否置顶。必须声明在 postData 之前：savedSnapshot 在 setup 阶段就会调一次 postData()，
 * 而管理员分支会立刻读它（声明在后会触发 TDZ：Cannot access before initialization）。
 */
const pinState = ref(false)
function postData() {
  return {
    ...form,
    tagIds: selectedTags.value.flatMap((tag) => (tag.id === undefined ? [] : [tag.id])),
    // 标签缓存落后时的占位文字只用于展示，不能发给服务端当新标签创建。
    tagNames: selectedTags.value.filter((tag) => !tag.unresolved).map((tag) => tag.name),
    // 只有管理员能改置顶：非管理员带上这个字段会被后端直接拒绝（403），所以按角色省略。
    ...(userStore.isAdmin ? { pinned: pinState.value } : {})
  }
}
// A completed request only saves its submitted snapshot, not subsequent edits.
const savedSnapshot = ref(JSON.stringify(postData()))
const dirty = computed(() => JSON.stringify(postData()) !== savedSnapshot.value)
const publishedPostId = ref<number>()
const editingPostId = computed(() => routePostId || publishedPostId.value)
defineExpose({ dirty })
const saveStatus = computed(() => {
  if (saving.value) return 'saving'
  if (!recentlySaved.value) return ''
  return dirty.value ? 'changed' : 'saved'
})

// ========== 发布设置（置顶 / 定时发布 / 历史版本） ==========
/** 当前文章状态（0 待审 / 1 已发布 / 2 已驳回 / 3 定时中）；新建文章为 null */
const postStatus = ref<number | null>(null)
/** 定时发布输入框（datetime-local 的本地时间字符串） */
const scheduledAtText = ref('')
/** 已经生效的定时时间（展示用：YYYY-MM-DD HH:mm） */
const currentScheduledAtText = ref('')

const publishStateLabel = computed(() => {
  if (postStatus.value === 1) return '已发布'
  if (postStatus.value === 3) return '定时发布中'
  if (postStatus.value === 2) return '已驳回（修改后可重新发布）'
  if (postStatus.value === 0) return '待审核'
  return '未发布（保存后才会出现在文章管理里）'
})

/** 修订历史抽屉 */
const showHistory = ref(false)
const revisions = ref<PostRevision[]>([])
const revisionsLoading = ref(false)
const revisionsError = ref('')
const restoringRevisionId = ref<number | null>(null)
let saveStatusTimer: ReturnType<typeof setTimeout> | undefined

function acceptSavedSnapshot(snapshot: string) {
  savedSnapshot.value = snapshot
  if (disposed) return
  recentlySaved.value = true
  clearTimeout(saveStatusTimer)
  saveStatusTimer = setTimeout(() => {
    recentlySaved.value = false
  }, 3000)
}

// 预览会卸载正文输入框。仅在正文未变化时恢复原选区，避免把光标放到已改写的文字上。
let bookmark:
  | {
      content: string
      start: number
      end: number
      direction: HTMLTextAreaElement['selectionDirection']
      scroll: number
    }
  | undefined

async function togglePreview() {
  if (!showPreview.value) {
    const ta = contentTextarea.value
    if (ta)
      bookmark = {
        content: form.content,
        start: ta.selectionStart,
        end: ta.selectionEnd,
        direction: ta.selectionDirection,
        scroll: ta.scrollTop
      }
    showPreview.value = true
    return
  }
  showPreview.value = false
  await nextTick()
  const ta = contentTextarea.value
  if (ta && bookmark?.content === form.content) {
    ta.setSelectionRange(bookmark.start, bookmark.end, bookmark.direction)
    ta.scrollTop = bookmark.scroll
  }
  bookmark = undefined
}

const renderedContent = computed(() => {
  if (!form.content) return ''
  // 与文章详情、页面正文共用同一条渲染链路，预览里点链接的行为才不会和线上不一致
  return renderMarkdown(form.content)
})

/**
 * 预览区的链接不能在编辑器里真的跳走：站内链接一跳就离开当前编辑页，
 * 未保存的改动全靠离开前的提示，体验很差。这里只拦站内跳转并给出提示，
 * 外链仍由渲染链路加好的 target="_blank" 交给浏览器新开标签。
 */
function onPreviewClick(event: MouseEvent): void {
  const target = event.target
  if (!(target instanceof Element)) return
  const anchor = target.closest('a[href]')
  if (!anchor) return
  const href = anchor.getAttribute('href')
  if (!href || !isInternalMarkdownHref(href)) return
  event.preventDefault()
  toast.info('预览中不跳转站内链接，发布后点击即可正常打开')
}

const wordCount = computed(() => {
  const text = form.content || ''
  return text.replace(/\s/g, '').length
})

const readingTime = computed(() => {
  // 与已发布列表/详情页共用同一个估算函数，避免同一篇文章在编辑器与前台显示不同时长。
  return estimateReadMinutes(form.content || '')
})

const saveStatusText = computed(() => {
  switch (saveStatus.value) {
    case 'saving':
      return '保存中...'
    case 'saved':
      return '已保存'
    case 'changed':
      return '有新改动未保存'
    default:
      return ''
  }
})

function categoryLabel(category: string) {
  const labels: Record<string, string> = {
    tech: '技术',
    life: '生活',
    study: '学习',
    other: '其他'
  }
  return labels[category] || category
}

function insertMarkdown(before: string, after: string) {
  const ta = contentTextarea.value
  if (!ta) return
  const start = ta.selectionStart,
    end = ta.selectionEnd
  const text = form.content
  const selected = text.substring(start, end)
  saveHistory()
  form.content = text.substring(0, start) + before + selected + after + text.substring(end)
  nextTick(() => {
    ta.focus()
    ta.setSelectionRange(start + before.length, start + before.length + selected.length)
  })
}

function insertCode() {
  insertMarkdown('`', '`')
}

function insertCodeBlock() {
  insertMarkdown('```\n', '\n```')
}

const LINK_TEXT_PLACEHOLDER = '链接文字'
const LINK_HREF_PLACEHOLDER = 'https://'

function insertLink() {
  const ta = contentTextarea.value
  if (!ta) return
  const start = ta.selectionStart,
    end = ta.selectionEnd
  const selected = form.content.substring(start, end).trim()

  // 方向由「选中内容是什么」决定，不能一律把选中内容当链接文字：
  // 选中地址 → [链接文字](选中地址)，等用户补可读文字；
  // 选中普通文字 → [选中文字](https://)，等用户补地址。
  // 占位符用 https:// 而不是裸 "url"：后者会渲染成 [文字](url) → 点开跳到本站 404
  // （见 utils/markdown.ts 的协议补全）。
  const selectionIsHref = looksLikeLinkTarget(selected)
  const text = selectionIsHref ? LINK_TEXT_PLACEHOLDER : selected || LINK_TEXT_PLACEHOLDER
  const href = selectionIsHref ? selected : LINK_HREF_PLACEHOLDER
  saveHistory()
  form.content =
    form.content.substring(0, start) + `[${text}](${href})` + form.content.substring(end)
  nextTick(() => {
    ta.focus()
    if (selectionIsHref) {
      // 全选「链接文字」占位，直接输入即可替换
      ta.setSelectionRange(start + 1, start + 1 + text.length)
    } else {
      // 全选 URL 占位，粘贴即可替换，不会留下占位符
      const urlStart = start + text.length + 3
      ta.setSelectionRange(urlStart, urlStart + href.length)
    }
  })
}

function insertTab(e: KeyboardEvent) {
  const ta = e.target as HTMLTextAreaElement
  const start = ta.selectionStart,
    end = ta.selectionEnd
  saveHistory()
  form.content = form.content.substring(0, start) + '  ' + form.content.substring(end)
  nextTick(() => ta.setSelectionRange(start + 2, start + 2))
}

// Undo/Redo
const history = ref([''])
const historyIndex = ref(0)
const currentHeading = ref('')

// 两秒合并窗口内的输入也可撤销；有新输入时不能重做旧分支。
const pendingHistory = computed(() => history.value[historyIndex.value] !== form.content)
const canUndo = computed(() => pendingHistory.value || historyIndex.value > 0)
const canRedo = computed(
  () => !pendingHistory.value && historyIndex.value < history.value.length - 1
)

function saveHistory() {
  if (history.value[historyIndex.value] === form.content) return
  if (historyIndex.value < history.value.length - 1) {
    history.value = history.value.slice(0, historyIndex.value + 1)
  }
  history.value.push(form.content)
  historyIndex.value = history.value.length - 1
  if (history.value.length > 50) {
    history.value.shift()
    historyIndex.value--
  }
}

let historyTimer: ReturnType<typeof setTimeout> | undefined = undefined
watch(
  () => form.content,
  () => {
    clearTimeout(historyTimer)
    historyTimer = setTimeout(() => saveHistory(), 2000)
  }
)

function undoAction() {
  if (canUndo.value) {
    saveHistory()
    historyIndex.value--
    form.content = history.value[historyIndex.value] ?? ''
  }
}

function redoAction() {
  if (canRedo.value) {
    historyIndex.value++
    form.content = history.value[historyIndex.value] ?? ''
  }
}

function insertHeading(level: string) {
  if (!level) return
  const prefix = '#'.repeat(parseInt(level)) + ' '
  const ta = contentTextarea.value
  if (!ta) return
  const start = ta.selectionStart
  const lineStart = form.content.lastIndexOf('\n', start - 1) + 1
  saveHistory()
  form.content = form.content.substring(0, lineStart) + prefix + form.content.substring(lineStart)
  currentHeading.value = ''
}

function clearFormat() {
  const ta = contentTextarea.value
  if (!ta) return
  const start = ta.selectionStart,
    end = ta.selectionEnd
  if (start === end) return
  const selected = form.content.substring(start, end)
  let cleaned = selected
    .replace(/\*\*(.+?)\*\*/g, '$1')
    .replace(/\*(.+?)\*/g, '$1')
    .replace(/~~(.+?)~~/g, '$1')
    .replace(/`(.+?)`/g, '$1')
    .replace(/<u>(.+?)<\/u>/g, '$1')
    .replace(/<mark>(.+?)<\/mark>/g, '$1')
  saveHistory()
  form.content = form.content.substring(0, start) + cleaned + form.content.substring(end)
}

async function uploadContentImage(e: Event) {
  const target = e.target as HTMLInputElement
  const file = target.files?.[0]
  if (!file) return
  uploadingImage.value = true
  try {
    const res = await mediaApi.uploadFile(file, 'article')
    // MediaVO 只带 fileUrl；拿不到地址就不能谎报「已插入」。
    const url = res.data?.fileUrl
    if (url) {
      const ta = contentTextarea.value
      const start = ta?.selectionStart ?? form.content.length
      const md = `\n![图片](${url})\n`
      saveHistory()
      form.content =
        form.content.substring(0, start) + md + form.content.substring(ta?.selectionEnd ?? start)
      toast.success('图片已插入')
    } else {
      toast.error('上传成功，但未取得图片地址')
    }
  } catch (err: unknown) {
    logger.error('upload content image error', { error: apiErrorMessage(err, 'unknown') })
    toast.error(apiErrorMessage(err, '图片上传失败'))
  } finally {
    uploadingImage.value = false
    target.value = ''
  }
}

// ========== 标签 ==========

const fetchTags = async () => {
  try {
    const response = await tagApi.getTagList()
    allTags.value = response.data || []
  } catch (err: unknown) {
    logger.error('Failed to fetch tags', { error: apiErrorMessage(err, 'unknown') })
  }
}

function filterTags() {
  const input = tagInput.value.trim().toLowerCase()
  if (!input) {
    filteredTags.value = []
    return
  }
  filteredTags.value = allTags.value
    .filter(
      (t) => t.name.toLowerCase().includes(input) && !selectedTags.value.find((s) => s.id === t.id)
    )
    .slice(0, 8)
}

function addTag() {
  const name = tagInput.value.trim()
  if (!name) return
  const existing = allTags.value.find((t) => t.name === name)
  if (existing) {
    if (!selectedTags.value.find((s) => s.id === existing.id)) selectedTags.value.push(existing)
  } else {
    if (!selectedTags.value.find((s) => s.name === name)) selectedTags.value.push({ name })
  }
  tagInput.value = ''
  filteredTags.value = []
}

function addSuggestedTag(tag: TagLike) {
  if (!selectedTags.value.find((s) => s.id === tag.id)) selectedTags.value.push(tag)
  tagInput.value = ''
  filteredTags.value = []
}

function removeTag(tag: TagLike) {
  selectedTags.value = selectedTags.value.filter((s) =>
    tag.id ? s.id !== tag.id : s.name !== tag.name
  )
}

async function createTagAndAdd() {
  const name = tagInput.value.trim()
  if (!name || selectedTags.value.find((s) => s.name === name)) return
  try {
    const res = await tagApi.createTag({ name })
    const newTag = res.data
    if (newTag && newTag.id) {
      selectedTags.value.push(newTag)
    }
    await fetchTags()
    tagInput.value = ''
    toast.success('标签已创建')
  } catch (err: unknown) {
    logger.error('create tag error', { error: apiErrorMessage(err, 'unknown') })
    toast.error(apiErrorMessage(err, '创建标签失败'))
  }
}

// ========== 封面图 ==========

async function handleCoverUpload(e: Event) {
  const target = e.target as HTMLInputElement
  const file = target.files?.[0]
  if (!file) return
  try {
    const res = await mediaApi.uploadFile(file, 'cover')
    form.coverImage = res.data?.fileUrl || ''
    toast.success('封面图上传成功')
  } catch (err: unknown) {
    logger.error('cover upload error', { error: apiErrorMessage(err, 'unknown') })
    toast.error(apiErrorMessage(err, '上传封面图失败'))
  }
  if (coverInput.value) coverInput.value.value = ''
}

function removeCover() {
  form.coverImage = ''
}

// ========== SEO 元数据 ==========

/**
 * 侧栏 SEO 面板独立于文章表单：`post_seo` 是单独一张表、单独的接口，
 * 保存文章不会顺带保存它，反之亦然（与后台「SEO 管理」页共用同一套后端）。
 */
const seoForm = reactive({ seoTitle: '', seoDescription: '', seoKeywords: '', ogImageUrl: '' })
const seoInfo = reactive({ loading: false, busy: false, error: '', notice: '' })

async function loadSeo() {
  const postId = editingPostId.value
  if (!postId) return
  seoInfo.loading = true
  seoInfo.error = ''
  try {
    const res = await seoApi.getDetail(Number(postId))
    const data = res.data
    seoForm.seoTitle = data?.seoTitle || ''
    seoForm.seoDescription = data?.seoDescription || ''
    seoForm.seoKeywords = data?.seoKeywords || ''
    seoForm.ogImageUrl = data?.ogImageUrl || ''
  } catch (err: unknown) {
    // 没有 SEO 记录时后端返回 404，等同于「尚未填写」，不是错误。
    if ((err as { response?: { status?: number } }).response?.status !== 404) {
      seoInfo.error = apiErrorMessage(err, 'SEO 元数据加载失败')
    }
  } finally {
    seoInfo.loading = false
  }
}

/** 空白字符串要显式存成 null，否则后台会存下空串、前台判定「有 SEO」但内容为空。 */
function seoPayload() {
  const blank = (value: string) => (value.trim() ? value.trim() : null)
  return {
    seoTitle: blank(seoForm.seoTitle),
    seoDescription: blank(seoForm.seoDescription),
    seoKeywords: blank(seoForm.seoKeywords),
    ogImageUrl: blank(seoForm.ogImageUrl)
  }
}

async function saveSeo() {
  const postId = editingPostId.value
  if (!postId || seoInfo.busy) return
  seoInfo.busy = true
  seoInfo.error = ''
  seoInfo.notice = ''
  try {
    await seoApi.update(Number(postId), seoPayload())
    seoInfo.notice = 'SEO 元数据已保存'
  } catch (err: unknown) {
    seoInfo.error = apiErrorMessage(err, 'SEO 保存失败')
  } finally {
    seoInfo.busy = false
  }
}

async function generateSeo() {
  const postId = editingPostId.value
  if (!postId || seoInfo.busy) return
  seoInfo.busy = true
  seoInfo.error = ''
  seoInfo.notice = ''
  try {
    const res = await seoApi.generate(Number(postId))
    const data = res.data
    if (data) {
      seoForm.seoTitle = data.seoTitle || ''
      seoForm.seoDescription = data.seoDescription || ''
      seoForm.seoKeywords = data.seoKeywords || ''
      seoForm.ogImageUrl = data.ogImageUrl || ''
    }
    seoInfo.notice = '已由模型生成并保存'
  } catch (err: unknown) {
    seoInfo.error = apiErrorMessage(err, '模型生成失败')
  } finally {
    seoInfo.busy = false
  }
}

// ========== AI 写作辅助 ==========

/** 内链候选带上本地「已插入」标记：插入过就禁用按钮，避免同一链接重复出现 */
type LinkSuggestionRow = LinkSuggestionVO & { used: boolean }

/**
 * 模型只产出候选：摘要/标题点选后才写进 `form`，标签点选后并进 `selectedTags`，
 * 选区改写/内链建议也只在作者显式点选后改动正文。全部不落库 ——
 * 真正保存仍由作者触发文章保存，避免「AI 悄悄改了我的文章」。
 */
const writing = reactive({
  busy: '' as
    | ''
    | 'summary'
    | 'tags'
    | 'titles'
    | 'polish'
    | 'continue'
    | 'shorten'
    | 'translate'
    | 'links',
  error: '',
  notice: '',
  summary: '',
  tags: [] as string[],
  titles: [] as string[],
  links: [] as LinkSuggestionRow[]
})
const selectedTagCandidates = ref<string[]>([])

/** 需要 postId 的生成动作共用；新建草稿时还没有 postId，这些动作不可用。 */
function currentPostId(): number | null {
  const postId = editingPostId.value
  return postId ? Number(postId) : null
}

/** 四个生成动作共用的收尾：忙标记、错误文案、提示文案。 */
async function runWriting(kind: 'summary' | 'tags' | 'titles' | 'links') {
  const postId = currentPostId()
  if (!postId || writing.busy) return
  writing.busy = kind
  writing.error = ''
  writing.notice = ''
  try {
    if (kind === 'summary') {
      const res = await llmApi.generateSummary({ postId })
      writing.summary = res.data?.summary || ''
      writing.notice = writing.summary ? '已生成摘要候选，点「采用」才会回填' : '模型没有给出摘要'
    } else if (kind === 'tags') {
      const res = await llmApi.generateTags({ postId })
      writing.tags = res.data?.tags || []
      // 新一批候选重置勾选状态，避免上一批的选中项残留
      selectedTagCandidates.value = []
      writing.notice = writing.tags.length ? '已推荐标签，点选后应用' : '模型没有给出可用的已有标签'
    } else if (kind === 'titles') {
      const res = await llmApi.generateTitles({ postId })
      writing.titles = res.data?.titles || []
      writing.notice = writing.titles.length ? '已生成标题备选，点击即填入' : '模型没有给出标题'
    } else {
      const res = await llmApi.suggestLinks(postId)
      // 重新生成就整体换新数组，「已插入」标记自然归零，与候选一一对应
      writing.links = (res.data?.suggestions || []).map((suggestion) => ({
        ...suggestion,
        used: false
      }))
      writing.notice = writing.links.length
        ? '已生成内链建议，点「插入」写进正文'
        : '模型没有给出可用的内链建议'
    }
  } catch (err: unknown) {
    writing.error = apiErrorMessage(err, '模型生成失败，请稍后重试')
  } finally {
    writing.busy = ''
  }
}

function generateSummary() {
  void runWriting('summary')
}

function generateTags() {
  void runWriting('tags')
}

function generateTitles() {
  void runWriting('titles')
}

function generateLinks() {
  void runWriting('links')
}

// --- 选区行内改写（润色/续写/精简/翻译） ------------------------------------

/** 后端对选区文本的硬上限；超长在前端直接拦下，省一次注定失败的模型调用 */
const INLINE_TEXT_LIMIT = 3000

/**
 * 选区改写共用入口。选区必须在 `await` 之前同步捕获：点按钮会把焦点带走，
 * 等模型返回后再读 `selectionStart` 拿到的可能已经是别处的光标。
 */
async function runInlineWriting(action: InlineWritingAction) {
  if (writing.busy) return
  const ta = contentTextarea.value
  const start = ta?.selectionStart ?? 0
  const end = ta?.selectionEnd ?? 0
  const selected = form.content.substring(start, end)
  if (!selected.trim()) {
    toast.info('请先在正文中选中一段文字')
    return
  }
  if (selected.length > INLINE_TEXT_LIMIT) {
    toast.info('选区过长，请最多选择 3000 字符')
    return
  }
  writing.busy = action
  writing.error = ''
  writing.notice = ''
  try {
    const res = await llmApi.inlineWriting({ action, text: selected })
    const output = res.data?.text || ''
    if (!output) {
      writing.notice = '模型没有返回文本'
      return
    }
    // 请求期间作者可能继续编辑；选区原文对不上就放弃拼接 —— 宁可不改，也不能替换错位置
    if (form.content.substring(start, end) !== selected) {
      writing.error = '正文在生成期间被修改，未应用模型结果，请重新选择后再试'
      return
    }
    saveHistory()
    if (action === 'continue') {
      // 前后都紧挨着非空白字符时补一个空格当边界，避免新句子粘在旧词上
      const charBefore = end > 0 ? form.content.charAt(end - 1) : ''
      const inserted =
        charBefore && !/\s/.test(charBefore) && !/^\s/.test(output) ? ` ${output}` : output
      form.content = form.content.substring(0, end) + inserted + form.content.substring(end)
      nextTick(() => {
        ta?.focus()
        ta?.setSelectionRange(end + inserted.length, end + inserted.length)
      })
      writing.notice = '续写完成，已插入选区之后'
    } else {
      form.content = form.content.substring(0, start) + output + form.content.substring(end)
      nextTick(() => {
        ta?.focus()
        // 光标落在替换后的文本末尾，作者可以就地继续输入
        ta?.setSelectionRange(start + output.length, start + output.length)
      })
      writing.notice =
        action === 'polish'
          ? '润色完成，已替换选区'
          : action === 'translate'
            ? '翻译完成，已替换选区'
            : '精简完成，已替换选区'
    }
  } catch (err: unknown) {
    writing.error = apiErrorMessage(err, '模型生成失败，请稍后重试')
  } finally {
    writing.busy = ''
  }
}

/**
 * 插入内链候选：正文输入框有焦点时插在光标处（与 insertLink 同一套光标逻辑，
 * 有选区则整体替换），没有焦点（比如刚点完按钮或正在预览）就追加到正文末尾。
 * 插入过一次就置 `used` 禁用按钮，避免同一链接重复出现。
 */
function insertLinkSuggestion(index: number) {
  const suggestion = writing.links[index]
  if (!suggestion || suggestion.used) return
  const markdown = `[${suggestion.anchor}](/post/${suggestion.targetPostId})`
  const ta = contentTextarea.value
  saveHistory()
  if (ta && document.activeElement === ta) {
    const start = ta.selectionStart
    const end = ta.selectionEnd
    form.content = form.content.substring(0, start) + markdown + form.content.substring(end)
    nextTick(() => {
      ta.focus()
      ta.setSelectionRange(start + markdown.length, start + markdown.length)
    })
  } else {
    // 追加成独立段落，避免链接直接粘在最后一行文字后面
    form.content = form.content ? `${form.content}\n\n${markdown}` : markdown
  }
  suggestion.used = true
  writing.notice = '内链已插入正文，记得保存文章'
}

/** 采用摘要候选：写进摘要输入框并清空候选（摘要同时计入未保存状态）。 */
function applySummary() {
  if (!writing.summary) return
  form.summary = writing.summary
  writing.summary = ''
  writing.notice = '摘要已填入，记得保存文章'
}

function isTagCandidateSelected(name: string): boolean {
  return selectedTagCandidates.value.includes(name)
}

function toggleTagCandidate(name: string): void {
  selectedTagCandidates.value = isTagCandidateSelected(name)
    ? selectedTagCandidates.value.filter((item) => item !== name)
    : [...selectedTagCandidates.value, name]
}

/**
 * 应用选中的标签候选。
 *
 * <p>候选名来自后端「已有标签池」，但仍按名字在本地 `allTags` 里再匹配一次：
 * 匹配到就用带 id 的完整对象（保存时能带上 tagIds），匹配不到才退回只带 name，
 * 与手动输入标签的既有行为一致。</p>
 */
function applyTags() {
  if (!selectedTagCandidates.value.length) return
  let added = 0
  for (const name of selectedTagCandidates.value) {
    if (selectedTags.value.some((tag) => tag.name === name)) continue
    const existing = allTags.value.find((tag) => tag.name === name)
    selectedTags.value.push(existing ? { ...existing } : { name })
    added += 1
  }
  selectedTagCandidates.value = []
  writing.tags = []
  writing.notice = added ? `已应用 ${added} 个标签，记得保存文章` : '这些标签已经在文章里了'
}

function applyTitle(candidate: string) {
  if (!candidate) return
  form.title = candidate
  writing.titles = []
  writing.notice = '标题已填入，记得保存文章'
}

// ========== 文章数据 ==========

const fetchPost = async () => {
  const postId = routePostId
  if (!postId) return
  try {
    const res = await postApi.getPostById(postId)
    const post = res.data
    form.title = post.title || ''
    form.content = post.content || ''
    form.summary = post.summary || ''
    form.category = post.category || ''
    form.coverImage = post.coverImage || ''
    selectedTags.value = post.tags || []
    postInfo.createTime = post.createTime || ''
    postInfo.viewCount = post.viewCount || 0
    postInfo.likeCount = post.likeCount || 0
    pinState.value = Boolean(post.pinnedAt)
    postStatus.value = typeof post.status === 'number' ? post.status : null
    currentScheduledAtText.value = post.scheduledAt
      ? formatDate(post.scheduledAt, 'YYYY-MM-DD HH:mm')
      : ''
  } catch (err: unknown) {
    logger.error('fetch post error', { error: apiErrorMessage(err, 'unknown') })
    toast.error(apiErrorMessage(err, '加载文章失败'))
  }
}

const fetchDraftById = async (draftId: string) => {
  try {
    const res = await postApi.getDraft(draftId)
    if (res.data) {
      currentDraftId.value = Number(draftId)
      publishedPostId.value = res.data.postId
      form.title = res.data.title || ''
      form.content = res.data.content || ''
      form.summary = res.data.summary || ''
      form.category = res.data.category || ''
      // 草稿接口只返回 tagIds；兼容旧版完整标签。即使标签池加载失败，也保留可移除的 ID。
      const tagsById = new Map(allTags.value.map((tag) => [tag.id, tag]))
      selectedTags.value = res.data.tags?.length
        ? res.data.tags
        : (res.data.tagIds ?? []).map(
            (id) => tagsById.get(id) ?? { id, name: `标签 #${id}`, unresolved: true }
          )
      form.coverImage = res.data.coverImage || ''
    }
  } catch (err: unknown) {
    logger.error('fetch draft by id error', { error: apiErrorMessage(err, 'unknown') })
    toast.error(apiErrorMessage(err, '加载草稿失败'))
  }
}

// ========== 保存与发布 ==========

const saveDraft = async (silent = false) => {
  if (saving.value || publishing.value || confirmingPublication.value) return
  if (!form.title && !form.content) {
    toast.warning('请输入标题或内容')
    return
  }
  const payload = postData()
  const snapshot = JSON.stringify(payload)
  saving.value = true
  recentlySaved.value = false
  try {
    const data = {
      ...payload,
      draftId: currentDraftId.value || undefined,
      ...(editingPostId.value ? { postId: Number(editingPostId.value) } : {})
    }
    const res = await postApi.saveDraft(data)
    currentDraftId.value =
      typeof res.data === 'number'
        ? res.data
        : res.data?.draftId || res.data?.id || currentDraftId.value
    acceptSavedSnapshot(snapshot)
  } catch (err: unknown) {
    logger.error('save draft error', { error: apiErrorMessage(err, 'unknown') })
    if (!silent) toast.error(apiErrorMessage(err, '保存草稿失败'))
  } finally {
    saving.value = false
  }
}

const publishPost = async () => {
  if (publishing.value || saving.value || confirmingPublication.value) return
  if (!form.title.trim()) {
    toast.warning('请输入文章标题')
    return
  }
  if (!form.content.trim()) {
    toast.warning('请输入文章内容')
    return
  }
  if (!form.category) {
    toast.warning('请选择文章分类')
    return
  }
  if (form.content.length > 300000) {
    toast.warning('文章内容不能超过30万字符')
    return
  }

  // Keep the opener enabled until the dialog has captured it for focus return.
  confirmingPublication.value = true
  try {
    const ok = await confirm('确定要发布此文章吗？')
    if (!ok) return
    confirmingPublication.value = false
    publishing.value = true
    const payload = postData()
    const snapshot = JSON.stringify(payload)
    const postId = editingPostId.value

    if (postId) {
      await postApi.updatePost(postId, payload)
      toast.success('文章更新成功')
    } else {
      const response = await postApi.createPost(payload)
      // The live API returns a numeric ID; retain compatibility with older object responses.
      const created = response.data as number | { id: number }
      publishedPostId.value = typeof created === 'number' ? created : created.id
      postStatus.value = 1
      toast.success('文章发布成功')
    }

    acceptSavedSnapshot(snapshot)
    if (currentDraftId.value) {
      try {
        await postApi.deleteDraft(currentDraftId.value)
      } catch {
        /* ignore */
      }
      currentDraftId.value = null
    }
    if (dirty.value) {
      toast.warning('文章已发布；发布期间的新改动仍未保存。')
      return
    }
    if (!disposed) await router.push('/')
  } catch (err: unknown) {
    logger.error('publish error', { error: apiErrorMessage(err, 'unknown') })
    toast.error(apiErrorMessage(err, '发布失败'))
  } finally {
    publishing.value = false
    confirmingPublication.value = false
  }
}

const autoSave = async () => {
  if (!dirty.value) return
  if (!form.title && !form.content) return
  await saveDraft(true)
}

// ========== 定时发布 ==========

/**
 * datetime-local 的值没有时区，按浏览器本地时区解析成绝对时间，再用 ISO（UTC）发给后端。
 * 后端会把它换算成服务器本地时间存库（与 createTime 同一套约定）。
 */
function toIsoFromLocal(localValue: string): string {
  return new Date(localValue).toISOString()
}

const schedulePublish = async () => {
  if (publishing.value || saving.value || confirmingPublication.value) return
  if (!form.title.trim()) {
    toast.warning('请输入文章标题')
    return
  }
  if (!form.content.trim()) {
    toast.warning('请输入文章内容')
    return
  }
  if (!form.category) {
    toast.warning('请选择文章分类')
    return
  }
  if (form.content.length > 300000) {
    toast.warning('文章内容不能超过30万字符')
    return
  }
  if (!scheduledAtText.value) {
    toast.warning('请选择定时发布的时间')
    return
  }
  const target = new Date(scheduledAtText.value)
  if (Number.isNaN(target.getTime())) {
    toast.warning('定时发布时间格式不正确')
    return
  }
  // 后端同样会校验（至少晚 5 分钟）；这里先拦一次，省掉一次必然失败的请求
  if (target.getTime() < Date.now() + 5 * 60 * 1000) {
    toast.warning('定时发布时间至少要晚于当前时间 5 分钟')
    return
  }

  confirmingPublication.value = true
  try {
    const ok = await confirm(
      `确定定时发布吗？文章会在 ${formatDate(target, 'YYYY-MM-DD HH:mm')} 自动上线。`
    )
    if (!ok) return
    confirmingPublication.value = false
    publishing.value = true
    const submitted = postData()
    const payload = { ...submitted, scheduledAt: toIsoFromLocal(scheduledAtText.value) }
    const postId = editingPostId.value

    if (postId) {
      await postApi.updatePost(postId, payload)
      toast.success('已更新定时发布时间')
    } else {
      const response = await postApi.createPost(payload)
      const created = response.data as number | { id: number }
      publishedPostId.value = typeof created === 'number' ? created : created.id
      toast.success('已设为定时发布')
    }

    postStatus.value = 3
    currentScheduledAtText.value = formatDate(target, 'YYYY-MM-DD HH:mm')
    acceptSavedSnapshot(JSON.stringify(submitted))
    if (currentDraftId.value) {
      try {
        await postApi.deleteDraft(currentDraftId.value)
      } catch {
        /* ignore */
      }
      currentDraftId.value = null
    }
  } catch (err: unknown) {
    logger.error('schedule error', { error: apiErrorMessage(err, 'unknown') })
    toast.error(apiErrorMessage(err, '定时发布失败'))
  } finally {
    publishing.value = false
    confirmingPublication.value = false
  }
}

/** 立即发布一篇定时中的文章，不再等到预定时间。 */
const publishNowFromEditor = async () => {
  const postId = editingPostId.value
  if (!postId || publishing.value) return
  const ok = await confirm('立即发布这篇定时中的文章吗？不再等到预定时间。')
  if (!ok) return
  publishing.value = true
  try {
    await postApi.publishNow(postId)
    postStatus.value = 1
    currentScheduledAtText.value = ''
    toast.success('文章已立即发布')
  } catch (err: unknown) {
    logger.error('publish now error', { error: apiErrorMessage(err, 'unknown') })
    toast.error(apiErrorMessage(err, '立即发布失败'))
  } finally {
    publishing.value = false
  }
}

// ========== 修订历史 ==========

const openHistory = async () => {
  const postId = editingPostId.value
  if (!postId) return
  showHistory.value = true
  revisionsLoading.value = true
  revisionsError.value = ''
  try {
    const response = await postApi.listRevisions(postId)
    revisions.value = response.data || []
  } catch (err: unknown) {
    logger.error('load revisions error', { error: apiErrorMessage(err, 'unknown') })
    revisionsError.value = '历史版本暂时无法加载。'
    revisions.value = []
  } finally {
    revisionsLoading.value = false
  }
}

const restoreRevisionFromHistory = async (revision: PostRevision) => {
  const postId = editingPostId.value
  if (!postId || restoringRevisionId.value !== null) return
  const ok = await confirm(
    `确定把文章恢复到 v${revision.revisionNo} 吗？当前内容会先被存成一条新版本，恢复错了还能再回来。`,
    '恢复历史版本'
  )
  if (!ok) return
  restoringRevisionId.value = revision.id
  try {
    const response = await postApi.restoreRevision(postId, revision.id)
    const restored = response.data
    if (restored) {
      form.title = restored.title || ''
      form.content = restored.content || ''
      form.summary = restored.summary || ''
      form.category = restored.category || ''
      form.coverImage = restored.coverImage || ''
      selectedTags.value = restored.tags || []
      postStatus.value = typeof restored.status === 'number' ? restored.status : postStatus.value
    }
    acceptSavedSnapshot(JSON.stringify(postData()))
    toast.success(`已恢复到 v${revision.revisionNo}`)
    showHistory.value = false
  } catch (err: unknown) {
    logger.error('restore revision error', { error: apiErrorMessage(err, 'unknown') })
    toast.error(apiErrorMessage(err, '恢复历史版本失败'))
  } finally {
    restoringRevisionId.value = null
  }
}

const deleteRevisionFromHistory = async (revision: PostRevision) => {
  const postId = editingPostId.value
  if (!postId) return
  const ok = await confirm(`确定删除 v${revision.revisionNo} 这条历史版本吗？`, '删除历史版本')
  if (!ok) return
  try {
    await postApi.deleteRevision(postId, revision.id)
    revisions.value = revisions.value.filter((item) => item.id !== revision.id)
    toast.success('已删除该历史版本')
  } catch (err: unknown) {
    logger.error('delete revision error', { error: apiErrorMessage(err, 'unknown') })
    toast.error(apiErrorMessage(err, '删除历史版本失败'))
  }
}

function handleBeforeUnload(e: BeforeUnloadEvent) {
  if (dirty.value) {
    e.preventDefault()
    e.returnValue = ''
  }
}

let autoSaveTimer: ReturnType<typeof setInterval> | undefined = undefined

onMounted(async () => {
  window.addEventListener('beforeunload', handleBeforeUnload)
  isLoading.value = true
  await fetchTags()
  if (disposed) return
  if (routePostId) {
    await fetchPost()
  } else if (typeof routeDraftId === 'string' && routeDraftId) {
    await fetchDraftById(routeDraftId)
  }
  if (disposed) return
  isLoading.value = false
  history.value = [form.content]
  historyIndex.value = 0
  savedSnapshot.value = JSON.stringify(postData())

  // SEO 面板要等 fetchPost 拿到 postId 之后才有 id 可查；编辑草稿的 postId 也可能来自草稿记录。
  // SEO 与草稿分开，不能让慢请求在切换文章后复活旧定时器。
  void loadSeo()

  autoSaveTimer = setInterval(() => {
    if (dirty.value) autoSave()
  }, 30000)
})

onUnmounted(() => {
  disposed = true
  window.removeEventListener('beforeunload', handleBeforeUnload)
  if (autoSaveTimer) {
    clearInterval(autoSaveTimer)
    autoSaveTimer = undefined
  }
  if (historyTimer) {
    clearTimeout(historyTimer)
    historyTimer = undefined
  }
  clearTimeout(saveStatusTimer)
})
</script>

<style scoped>
/* 主页面 */
.post-edit-page {
  max-width: 1400px;
  margin: 0 auto;
  padding: 20px 24px 48px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

/* 返回按钮 */
.back-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 44px;
  padding-inline: 14px;
  background: var(--surface-primary);
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  color: var(--text-secondary);
  cursor: pointer;
  font-size: var(--text-sm);
  transition:
    color var(--transition-fast),
    border-color var(--transition-fast);
  width: fit-content;
}

.back-btn:hover {
  color: var(--accent);
  border-color: var(--accent);
}

/* 加载状态 */
.loading-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 16px;
  padding: 56px;
  border-radius: var(--radius-xl);
  background: var(--surface-primary);
  border: 1px solid var(--border-light);
  color: var(--text-muted);
}

.loading-spinner {
  width: 40px;
  height: 40px;
  border: 3px solid var(--border);
  border-top-color: var(--primary);
  border-radius: 50%;
  animation: spin 1s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

/* 编辑容器 */
.edit-container {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: var(--spacing-lg);
  align-items: start;
}

/* 编辑器头部 */
.editor-header {
  grid-column: 1 / -1;
  padding: 18px 22px;
  border-radius: var(--radius-xl);
  background: var(--surface-primary);
  border: 1px solid var(--border-light);
}

.header-top {
  display: flex;
  align-items: center;
  gap: 14px;
}

.title-input {
  flex: 1;
  min-width: 0;
  border: none;
  font-size: var(--text-2xl);
  font-weight: 700;
  background: transparent;
  color: var(--text-primary);
  overflow-wrap: break-word;
  word-break: break-word;
}

.title-input:focus {
  outline: none;
}
/* 键盘焦点环：`:focus` 的 outline:none 会吃掉全局焦点环，这里补回来。 */
.title-input:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.title-input::placeholder {
  color: var(--text-muted);
}

.header-actions {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
  flex-shrink: 0;
}

.save-status {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--text-xs);
  color: var(--text-muted);
  min-width: 70px;
  text-align: right;
  transition: all var(--transition);
}

.save-status.saving {
  color: var(--primary);
}

.save-status.saved {
  color: var(--success);
}

.spin {
  animation: spin 1s linear infinite;
}

.header-meta {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
  margin-top: var(--spacing-sm);
  font-size: var(--text-xs);
  color: var(--text-muted);
  flex-wrap: wrap;
}

.meta-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.meta-sep {
  opacity: 0.5;
}

.meta-category,
.meta-time {
  color: var(--text-secondary);
}

/* 编辑器主体 */
.editor-main-wrapper {
  grid-column: 1;
  /* 网格项默认 min-width:auto，会让 .toolbar 的 overflow-x:auto 失效并把整页撑宽 */
  min-width: 0;
}

.editor-body {
  border-radius: var(--radius-xl);
  background: var(--surface-primary);
  border: 1px solid var(--border-light);
  overflow: hidden;
  min-height: 500px;
}

/* 工具栏 */
.toolbar {
  display: flex;
  align-items: center;
  gap: 2px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--border-light);
  background: var(--surface-secondary);
  flex-wrap: wrap;
}

.toolbar-group {
  display: flex;
  align-items: center;
  gap: 2px;
}

.tool-btn {
  width: 36px;
  height: 36px;
  border: none;
  background: transparent;
  border-radius: var(--radius-sm);
  cursor: pointer;
  font-size: var(--text-sm);
  color: var(--text-secondary);
  display: flex;
  align-items: center;
  justify-content: center;
  transition:
    background var(--transition-fast),
    color var(--transition-fast);
  flex-shrink: 0;
}

.tool-btn:hover:not(:disabled) {
  background: var(--accent-light);
  color: var(--accent);
}

.tool-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.toolbar-divider {
  width: 1px;
  height: 20px;
  background: var(--border-light);
  margin: 0 4px;
  flex-shrink: 0;
}

.font-size-select {
  width: auto;
  height: 36px;
  padding: 0 10px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--surface-primary);
  font-size: var(--text-xs);
  color: var(--text-secondary);
  cursor: pointer;
}

.font-size-select:focus-visible {
  border-color: var(--accent);
  outline: 2px solid var(--accent-light);
}

.upload-progress {
  position: relative;
  width: 100px;
  height: 20px;
  background: var(--border);
  border-radius: var(--radius-full);
  overflow: hidden;
  margin-left: var(--spacing-sm);
  flex-shrink: 0;
}

.upload-progress-bar {
  position: absolute;
  left: 0;
  top: 0;
  height: 100%;
  background: linear-gradient(90deg, var(--primary-start), var(--primary-end));
  transition: width 0.3s ease;
  border-radius: var(--radius-full);
}

.upload-progress-text {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: var(--text-2xs);
  color: var(--text-inverse);
  text-shadow: 0 1px 2px rgba(0, 0, 0, 0.3);
}

/* 编辑器内容区 */
.editor-content {
  position: relative;
}

.content-input {
  width: 100%;
  min-height: 460px;
  padding: 20px;
  border: none;
  font-size: var(--text-base);
  line-height: 1.9;
  color: var(--text-primary);
  background: transparent;
  resize: vertical;
  font-family: var(--font-mono), monospace;
}

.content-input:focus {
  outline: none;
}
.content-input:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.content-input::placeholder {
  color: var(--text-muted);
}

.editor-preview {
  padding: var(--spacing-lg);
  min-height: 460px;
}

.empty-preview {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--spacing-md);
  height: 300px;
  color: var(--text-muted);
}

/* 侧边栏 */
.editor-sidebar {
  grid-column: 2;
  display: flex;
  flex-direction: column;
  gap: var(--spacing-md);
}

.sidebar-section {
  padding: 18px;
  border-radius: var(--radius-xl);
  background: var(--surface-primary);
  border: 1px solid var(--border-light);
}

.sidebar-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--text-sm);
  font-weight: 600;
  margin-bottom: 14px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--border-light);
  color: var(--text-primary);
}

.form-group {
  margin-bottom: 0;
}

.form-label {
  display: block;
  font-size: var(--text-xs);
  font-weight: 500;
  color: var(--text-secondary);
  margin-bottom: 6px;
}

.summary-input {
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  font-size: var(--text-sm);
  color: var(--text-primary);
  background: var(--surface-primary);
  resize: vertical;
  line-height: 1.6;
}

.summary-input:focus-visible {
  border-color: var(--accent);
  outline: 2px solid var(--accent-light);
  outline-offset: 1px;
}

.char-hint {
  display: block;
  text-align: right;
  font-size: var(--text-2xs);
  color: var(--text-muted);
  margin-top: 4px;
}

/* 超过建议长度只提示、不阻止保存：搜索引擎会自己截断，作者仍应能看到真实字数。 */
.char-hint[data-over='true'] {
  color: var(--warning);
}

/* ========== 发布设置 / 修订历史 ========== */

.publish-state {
  margin: 0 0 12px;
  font-size: var(--text-xs);
  color: var(--text-secondary);
}

.publish-state strong {
  color: var(--text-primary);
}

.publish-state-time {
  display: block;
  margin-top: 4px;
  /* 文字用 --warning-ink：色板色 --warning 压浅底过不了 AA（见 variables.css 注释） */
  color: var(--warning-ink);
}

.setting-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: 12px;
  font-size: var(--text-sm);
  color: var(--text-primary);
  cursor: pointer;
}

.setting-row input[type='checkbox'] {
  width: 16px;
  height: 16px;
  margin: 2px 0 0;
  accent-color: var(--accent);
}

.setting-row small {
  display: block;
  margin-top: 2px;
  font-size: var(--text-2xs);
  color: var(--text-muted);
}

.schedule-group {
  display: grid;
  gap: 8px;
  margin-bottom: 12px;
}

.schedule-group .char-hint {
  text-align: left;
  margin-top: 0;
}

.history-backdrop {
  position: fixed;
  inset: 0;
  z-index: var(--z-modal-backdrop);
  display: flex;
  justify-content: flex-end;
  background: var(--scrim);
}

.history-panel {
  position: relative;
  z-index: var(--z-modal);
  display: flex;
  flex-direction: column;
  width: min(440px, 100%);
  height: 100%;
  padding: 20px;
  overflow-y: auto;
  border-radius: 0;
  box-shadow: var(--shadow-2xl);
  color: var(--text-primary);
}

.history-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--border-light);
}

.history-head h3 {
  margin: 0;
  font-size: var(--text-base);
}

.history-hint {
  margin: 12px 0;
  font-size: var(--text-2xs);
  color: var(--text-muted);
}

.history-state {
  margin: 12px 0;
  font-size: var(--text-sm);
  color: var(--text-secondary);
}

.history-state--error {
  color: var(--error-ink);
}

.history-list {
  display: grid;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.history-item {
  padding: 12px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--surface-primary);
}

.history-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  font-size: var(--text-2xs);
  color: var(--text-muted);
}

.history-meta strong {
  color: var(--accent);
  font-size: var(--text-xs);
}

.history-title {
  margin: 6px 0 10px;
  font-size: var(--text-sm);
  font-weight: 600;
  color: var(--text-primary);
  overflow-wrap: anywhere;
}

.history-actions {
  display: flex;
  gap: 6px;
}

.form-input {
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  font-size: var(--text-base);
  background: var(--surface-primary);
  color: var(--text-primary);
}

.form-input:focus-visible {
  border-color: var(--accent);
  outline: 2px solid var(--accent-light);
  outline-offset: 1px;
}

/* SEO 侧栏面板 */
.seo-hint {
  font-size: var(--text-xs);
  line-height: 1.6;
  color: var(--text-muted);
  margin: 0 0 14px;
}

.seo-textarea {
  resize: vertical;
  line-height: 1.6;
}

.seo-status {
  font-size: var(--text-xs);
  line-height: 1.6;
  margin: 0 0 12px;
  padding: 8px 10px;
  border-radius: var(--radius);
}

.seo-status[data-state='ok'] {
  color: var(--success);
  background: var(--success-light);
}

.seo-status[data-state='error'] {
  color: var(--error);
  background: var(--error-light);
}

.seo-actions {
  display: flex;
  gap: var(--spacing-sm);
}

.seo-actions .btn {
  flex: 1;
}

/* AI 写作：动作入口并排，候选区各自一块，点选前不改动任何表单字段 */
.ai-writing-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-sm);
  margin-bottom: 12px;
}

.ai-writing-actions .btn {
  flex: 1 1 auto;
}

.ai-candidate {
  display: grid;
  gap: 10px;
  margin-bottom: 12px;
  padding: 11px 12px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--bg-secondary);
}

.ai-candidate-text {
  margin: 0;
  color: var(--text-secondary);
  font-size: var(--text-sm);
  line-height: 1.7;
  white-space: pre-wrap;
}

.ai-candidate-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.ai-tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
  padding: 11px 12px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--bg-secondary);
}

.ai-tag-chip {
  padding: 4px 10px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius-full);
  background: var(--surface-primary);
  color: var(--text-secondary);
  font: inherit;
  font-size: var(--text-xs);
  cursor: pointer;
}

.ai-tags .ai-candidate-actions {
  flex: 1 1 100%;
}

.ai-tag-chip[data-selected='true'] {
  border-color: var(--accent);
  background: var(--accent);
  color: var(--contrast-fg);
}

.ai-titles {
  display: grid;
  gap: 8px;
  margin-bottom: 12px;
  padding: 11px 12px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--bg-secondary);
}

.ai-title-option {
  width: 100%;
  padding: 9px 11px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--surface-primary);
  color: var(--text-primary);
  font: inherit;
  font-size: var(--text-sm);
  line-height: 1.6;
  text-align: start;
  cursor: pointer;
}

.ai-title-option:hover {
  border-color: var(--accent);
  color: var(--accent);
}

/* 选区改写：动作行 + 一句话说明，常驻卡片（不依赖是否已保存文章） */
.ai-inline {
  margin-bottom: 12px;
}

.ai-inline .ai-writing-actions {
  margin-bottom: 6px;
}

.ai-inline-hint {
  margin: 0;
  font-size: var(--text-2xs);
  line-height: 1.6;
  color: var(--text-muted);
}

/* 内链建议：逐条一块，结构与其它候选区一致 */
.ai-links {
  display: grid;
  gap: 10px;
  margin-bottom: 12px;
}

.ai-link-list {
  display: grid;
  gap: 8px;
}

.ai-link-item {
  display: grid;
  gap: 4px;
  padding: 11px 12px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--bg-secondary);
}

.ai-link-anchor {
  margin: 0;
  font-size: var(--text-sm);
  font-weight: 600;
  color: var(--text-primary);
  overflow-wrap: anywhere;
}

.ai-link-meta {
  margin: 0;
  font-size: var(--text-xs);
  color: var(--text-secondary);
}

.ai-link-reason {
  margin: 0;
  font-size: var(--text-xs);
  line-height: 1.6;
  color: var(--text-muted);
}

.ai-link-item .btn {
  justify-self: start;
  margin-top: 2px;
}

/* 封面图上传 */
.cover-upload {
  margin-top: var(--spacing-sm);
}

.cover-preview {
  position: relative;
  display: inline-block;
  width: 100%;
  border-radius: var(--radius-lg);
  overflow: hidden;
}

.cover-preview img {
  width: 100%;
  max-height: 160px;
  object-fit: cover;
  border-radius: var(--radius-lg);
}

.remove-cover {
  position: absolute;
  top: 8px;
  right: 8px;
  display: grid;
  place-items: center;
  width: 36px;
  height: 36px;
  background: var(--preview-scrim);
  color: var(--contrast-fg);
  border: none;
  border-radius: var(--radius);
  cursor: pointer;
  font-size: var(--text-sm);
}

.remove-cover:hover {
  background: var(--error);
}

.upload-btn {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 26px 16px;
  background: var(--surface-secondary);
  border: 1px dashed var(--border-light);
  border-radius: var(--radius-lg);
  color: var(--text-muted);
  cursor: pointer;
  transition:
    border-color var(--transition-fast),
    color var(--transition-fast);
  width: 100%;
}

.upload-btn:hover {
  border-color: var(--primary);
  color: var(--primary);
  background: var(--primary-light);
}

.upload-hint {
  font-size: var(--text-2xs);
  opacity: 0.7;
}

/* 标签选择 */
.tag-input-container {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: var(--spacing-sm);
  border: 1px solid var(--glass-border);
  border-radius: var(--radius);
  min-height: 40px;
  background: var(--glass-bg);
  transition: all var(--transition);
}

.tag-input-container:focus-within {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px var(--primary-light);
}

.selected-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.tag-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  background: var(--primary-light);
  color: var(--primary);
  border-radius: var(--radius-sm);
  font-size: var(--text-xs);
  font-weight: 500;
}

.remove-tag {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: none;
  border: none;
  color: inherit;
  cursor: pointer;
  padding: 0;
  line-height: 1;
  opacity: 0.6;
  transition: all var(--transition);
  border-radius: var(--radius-full);
}

.remove-tag:hover {
  opacity: 1;
  background: var(--primary);
  color: white;
}

.tag-input {
  flex: 1;
  min-width: 80px;
  border: none;
  font-size: var(--text-sm);
  background: transparent;
  color: var(--text-primary);
  padding: 2px 4px;
}

.tag-input:focus {
  outline: none;
}
.tag-input:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.tag-input::placeholder {
  color: var(--text-muted);
}

.suggested-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-top: 8px;
}

.suggested-tag {
  min-height: 30px;
  padding: 2px 10px;
  font-size: var(--text-xs);
  background: var(--surface-secondary);
  color: var(--text-secondary);
  border: 1px solid var(--border-light);
  border-radius: var(--radius-sm);
  cursor: pointer;
}

.suggested-tag:hover {
  border-color: var(--accent);
  color: var(--accent);
  background: var(--accent-light);
}

.no-tags {
  margin-top: 8px;
}

.btn-text {
  background: none;
  border: none;
  color: var(--accent);
  cursor: pointer;
  font-size: var(--text-xs);
  padding: 4px 0;
}

.btn-text:hover {
  text-decoration: underline;
}

.btn-xs {
  font-size: var(--text-xs);
}

/* 响应式 */
@media (max-width: 1020px) {
  .edit-container {
    grid-template-columns: 1fr;
  }

  .editor-sidebar {
    grid-column: 1;
  }

  .header-top {
    flex-direction: column;
    align-items: stretch;
  }

  .header-actions {
    justify-content: flex-end;
  }

  .post-edit-page {
    padding: 20px 16px 40px;
  }

  .title-input {
    font-size: var(--text-xl);
  }
}

@media (max-width: 768px) {
  .editor-body {
    min-height: 300px;
  }

  .content-input {
    min-height: 300px;
    padding: 16px;
    font-size: var(--text-base);
  }

  .toolbar {
    overflow-x: auto;
    flex-wrap: nowrap;
    -webkit-overflow-scrolling: touch;
  }

  .editor-header {
    padding: 16px;
  }
}

@media (max-width: 480px) {
  .header-actions {
    flex-wrap: wrap;
    gap: 6px;
  }

  .save-status {
    width: 100%;
    text-align: left;
    order: -1;
  }
}
</style>
