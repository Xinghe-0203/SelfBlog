<script setup lang="ts">
import { computed, ref } from 'vue'
import type { SiteSettings } from '@/stores/site'
import Icon from '@/components/common/Icon.vue'

type GlassValues = Pick<
  SiteSettings,
  | 'glassStyle'
  | 'glassHighlight'
  | 'glassSaturation'
  | 'glassCornerRadius'
  | 'surfaceOpacity'
  | 'surfaceBlur'
>
const props = defineProps<{
  draft: GlassValues &
    Pick<SiteSettings, 'glassMode' | 'siteTitle' | 'siteDescription' | 'radiusScale'>
  opacity: number
  blur: number
  background: Record<string, string>
}>()
const emit = defineEmits<{ update: [changes: Partial<GlassValues>] }>()
const enabled = computed(() => props.draft.glassMode !== 'off')
const liquid = computed(() => enabled.value && props.draft.glassStyle === 'liquid')
const mobile = ref(false)
const siteBackground = ref(false)

const apple: GlassValues = {
  glassStyle: 'liquid',
  glassHighlight: '58',
  glassSaturation: '145',
  glassCornerRadius: '24',
  surfaceOpacity: '76',
  surfaceBlur: '24'
}
const defaults: GlassValues = {
  glassStyle: 'classic',
  glassHighlight: '38',
  glassSaturation: '135',
  glassCornerRadius: '0',
  surfaceOpacity: '88',
  surfaceBlur: '12'
}

const sliders = [
  { key: 'glassHighlight', label: '边缘高光', min: 0, max: 100 },
  { key: 'glassSaturation', label: '背景饱和度', min: 100, max: 180 },
  { key: 'glassCornerRadius', label: '玻璃圆角', min: 6, max: 40 }
] as const
type Slider = (typeof sliders)[number]

function valueFor(slider: Slider): number {
  const n = Number(props.draft[slider.key])
  if (slider.key === 'glassCornerRadius' && (!Number.isInteger(n) || n < 6 || n > 40)) return 0
  return Number.isInteger(n) && n >= slider.min && n <= slider.max
    ? n
    : Number(defaults[slider.key])
}
const radius = computed(() => valueFor(sliders[2]))
function readout(slider: Slider) {
  if (slider.key === 'glassCornerRadius') return radius.value ? radius.value + ' px' : '随主题'
  return valueFor(slider) + '%'
}
function changeSlider(slider: Slider, event: Event) {
  const input = event.target as HTMLInputElement
  if (!input.disabled && input.validity.valid) emit('update', { [slider.key]: input.value })
}

// 预览参数只挂在缩略图节点上，不触碰站点 DOM、store 或首屏缓存。
const previewVars = computed(() => {
  const preset = props.draft.radiusScale
  const scales: Record<string, number> = { none: 0, sharp: 7, soft: 21, round: 26 }
  const base = scales[preset] ?? (liquid.value ? 28 : 18)
  const custom = radius.value
  const saturation = liquid.value ? valueFor(sliders[1]) : 105
  return {
    '--studio-opacity': enabled.value ? props.opacity + '%' : '100%',
    '--studio-filter':
      enabled.value && props.blur ? `blur(${props.blur}px) saturate(${saturation}%)` : 'none',
    '--studio-highlight': (liquid.value ? valueFor(sliders[0]) : 0) + '%',
    '--studio-card-radius': (custom || base) + 'px',
    '--studio-nav-radius': (custom || 9999) + 'px'
  }
})
</script>

<template>
  <div data-panel="glass-studio" data-glass-studio>
    <div class="studio">
      <div class="controls">
        <label class="field">
          玻璃样式
          <select
            data-setting="glassStyle"
            :value="draft.glassStyle"
            :disabled="!enabled"
            @change="emit('update', { glassStyle: ($event.target as HTMLSelectElement).value })"
          >
            <option value="classic">经典玻璃</option>
            <option value="liquid">液态玻璃</option>
          </select>
        </label>
        <div class="actions">
          <button
            type="button"
            class="btn btn-primary btn-sm"
            data-action="apple-glass"
            data-glass-preset="apple"
            :disabled="!enabled"
            @click="emit('update', apple)"
          >
            一键应用 Apple 风格
          </button>
          <button
            type="button"
            class="btn btn-ghost btn-sm"
            data-action="reset-glass"
            :disabled="!enabled"
            @click="emit('update', defaults)"
          >
            恢复默认玻璃参数
          </button>
        </div>
        <p class="hint">
          {{
            !enabled
              ? '先开启上方的玻璃感卡片。'
              : !liquid
                ? '经典与液态共用圆角。选择液态玻璃后可调整高光和饱和度。'
                : '可在上方继续调整不透明度和模糊。'
          }}
          预设和恢复只改玻璃参数，保存后生效。
        </p>
        <div v-for="slider in sliders" :key="slider.key" class="field">
          <div class="field-head">
            <label :for="'studio-' + slider.key">{{ slider.label }}</label>
            <label v-if="slider.key === 'glassCornerRadius'" class="check">
              <input
                type="checkbox"
                data-action="auto-radius"
                :checked="!radius"
                :disabled="!enabled"
                @change="
                  emit('update', { glassCornerRadius: radius ? '0' : apple.glassCornerRadius })
                "
              />
              跟随主题
            </label>
          </div>
          <div class="range">
            <input
              type="range"
              :id="'studio-' + slider.key"
              :data-setting="slider.key"
              :min="slider.min"
              :max="slider.max"
              step="1"
              :value="valueFor(slider) || slider.min"
              :aria-valuetext="readout(slider)"
              :disabled="slider.key === 'glassCornerRadius' ? !enabled || !radius : !liquid"
              @input="changeSlider(slider, $event)"
            />
            <code>{{ readout(slider) }}</code>
          </div>
        </div>
      </div>
      <div class="preview-column">
        <div class="field-head">
          <strong>局部预览</strong>
          <div class="sizes" role="group" aria-label="预览尺寸">
            <button type="button" :aria-pressed="!mobile" @click="mobile = false">桌面</button>
            <button type="button" :aria-pressed="mobile" @click="mobile = true">手机</button>
          </div>
        </div>
        <div class="stage">
          <div
            data-preview="glass"
            class="sample"
            :class="{ mobile, liquid }"
            :style="[siteBackground ? background : null, previewVars]"
            aria-hidden="true"
          >
            <div class="surface sample-nav">
              <Icon name="logo" :size="18" /><span>首页</span><span>归档</span><span>关于</span>
              <Icon :name="mobile ? 'menu' : 'search'" :size="16" />
            </div>
            <div class="surface sample-card">
              <strong>{{ draft.siteTitle || '博客预览' }}</strong>
              <p>{{ draft.siteDescription }}</p>
            </div>
          </div>
        </div>
        <label class="check">
          <input type="checkbox" v-model="siteBackground" data-action="preview-site-background" />
          使用本页设置的背景
        </label>
        <p class="hint">仅示意前台导航与卡片。实际透明度会随背景、深色模式及系统辅助功能调整。</p>
      </div>
    </div>
  </div>
</template>

<style scoped>
[data-panel='glass-studio'] {
  container-type: inline-size;
  grid-template-columns: minmax(0, 1fr);
}
.studio,
.controls,
.preview-column,
.field {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  align-content: start;
  gap: 12px;
  font-size: var(--text-sm);
}
.studio {
  gap: 22px;
}
@container (min-width: 640px) {
  .studio {
    grid-template-columns: minmax(0, 1fr) minmax(0, 1.1fr);
  }
}
.field {
  gap: 5px;
}
.field-head,
.range,
.check,
.actions,
.sizes {
  display: flex;
  align-items: center;
  gap: 8px;
}
.field-head,
.actions {
  flex-wrap: wrap;
}
.field-head {
  justify-content: space-between;
}
.check,
.hint {
  font-size: var(--text-xs);
  line-height: 1.6;
  color: var(--text-muted);
}
.check {
  min-height: 26px;
  cursor: pointer;
}
input {
  accent-color: var(--accent);
}
input[type='range'] {
  min-width: 0;
  flex: 1;
  height: 26px;
}
input[type='checkbox'] {
  width: 17px;
  height: 17px;
}
select {
  min-width: 0;
  min-height: 44px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  padding: 8px 10px;
  font-size: var(--text-base);
  background: var(--surface-primary);
  color: var(--text-primary);
}
code {
  min-width: 55px;
  text-align: right;
  font-size: var(--text-xs);
}
.sizes {
  background: var(--bg-secondary);
  border-radius: var(--radius);
  gap: 0;
  padding: 3px;
}
.sizes button {
  color: var(--text-secondary);
  padding: 6px 13px;
  border-radius: var(--radius-sm);
  font-size: var(--text-xs);
}
.sizes button[aria-pressed='true'] {
  background: var(--surface-primary);
  color: var(--text-primary);
  box-shadow: var(--shadow-xs);
}
.stage {
  display: grid;
  justify-items: center;
  background: var(--surface-secondary);
  border: 1px solid var(--border-light);
  border-radius: var(--radius-lg);
}
.sample {
  display: grid;
  align-content: space-between;
  gap: 20px;
  min-height: 230px;
  width: 100%;
  padding: clamp(12px, 3cqi, 24px);
  border-radius: inherit;
  background:
    radial-gradient(ellipse 84% 74% at 87% 98%, #f4b5a5 0%, transparent 86%),
    radial-gradient(ellipse 78% 82% at 6% 14%, #759dff 0%, transparent 92%),
    linear-gradient(135deg, #ccecff 18%, #b6c9ed 58%, #d7bcfa);
}
.sample.mobile {
  max-width: 218px;
  min-height: 276px;
  padding: 14px;
}
.surface {
  background: var(--surface-primary);
  color: var(--text-primary);
  border: 1px solid var(--border-light);
}
@supports (backdrop-filter: blur(1px)) or (-webkit-backdrop-filter: blur(1px)) {
  .surface {
    background: color-mix(in srgb, var(--surface-primary) var(--studio-opacity), transparent);
    backdrop-filter: var(--studio-filter);
    -webkit-backdrop-filter: var(--studio-filter);
  }
}
.liquid .surface {
  --rim: color-mix(in srgb, white var(--studio-highlight), transparent);
  border-color: var(--rim);
  background-image: linear-gradient(
    160deg,
    color-mix(in srgb, var(--rim) 28%, transparent),
    transparent 50%
  );
  box-shadow:
    inset 0 1px 0 var(--rim),
    0 12px 26px rgb(20 40 100 / 12%);
}
.sample-nav {
  display: flex;
  gap: clamp(6px, 2cqi, 15px);
  align-items: center;
  justify-content: space-between;
  padding: 11px 16px;
  font-size: var(--text-2xs);
  border-radius: var(--studio-nav-radius);
}
.mobile .sample-nav span {
  display: none;
}
.sample-card {
  padding: 20px;
  border-radius: var(--studio-card-radius);
  overflow-wrap: anywhere;
}
.sample-card strong {
  font-size: var(--text-lg);
}
.sample-card p {
  font-size: var(--text-xs);
  margin-top: 5px;
}
.sample-card strong,
.sample-card p {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
}
@media (prefers-reduced-transparency: reduce), (prefers-contrast: more), (forced-colors: active) {
  .sample .surface {
    background: var(--surface-primary);
    border-color: var(--border-light);
    box-shadow: none;
    backdrop-filter: none;
    -webkit-backdrop-filter: none;
  }
}
</style>
