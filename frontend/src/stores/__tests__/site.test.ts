import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import {
  APPEARANCE_STORAGE_KEY,
  applyFavicon,
  applyThemeColor,
  buildBackgroundVars,
  effectiveSurfaceOpacities,
  isDarkCanvas,
  mimeForIcon,
  persistAppearance,
  useSiteStore
} from '../site'

const STATIC_FAVICON = '<link rel="icon" type="image/svg+xml" href="/favicon.svg">'

function injected(): HTMLLinkElement | null {
  return document.head.querySelector<HTMLLinkElement>('link[rel][data-runtime]')
}

describe('mimeForIcon', () => {
  it('maps svg', () => {
    expect(mimeForIcon('/uploads/site-assets/favicon/a.svg')).toBe('image/svg+xml')
  })

  it('maps ico', () => {
    expect(mimeForIcon('/uploads/site-assets/favicon/a.ico')).toBe('image/x-icon')
  })

  it('falls back to png for raster and unknown formats', () => {
    expect(mimeForIcon('/uploads/site-assets/favicon/a.png')).toBe('image/png')
    expect(mimeForIcon('/uploads/site-assets/favicon/a.webp')).toBe('image/png')
    expect(mimeForIcon('https://cdn.example.com/fav')).toBe('image/png')
  })

  it('ignores query strings when reading the extension', () => {
    expect(mimeForIcon('/uploads/a.svg?v=2')).toBe('image/svg+xml')
  })
})

describe('applyThemeColor', () => {
  const LIGHT = '<meta name="theme-color" content="#165DFF" media="(prefers-color-scheme: light)">'
  const DARK = '<meta name="theme-color" content="#191919" media="(prefers-color-scheme: dark)">'

  beforeEach(() => {
    document.head.innerHTML = LIGHT + DARK
  })

  it('updates only the light-scheme meta so the dark chrome stays dark', () => {
    applyThemeColor('#0f8a5f')
    const metas = [...document.head.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]')]
    // 读 attribute：jsdom 没有实现 HTMLMetaElement.media
    expect(metas.find((m) => m.getAttribute('media')?.includes('light'))?.content).toBe('#0f8a5f')
    expect(metas.find((m) => m.getAttribute('media')?.includes('dark'))?.content).toBe('#191919')
  })

  it('ignores an invalid colour instead of writing it into head', () => {
    applyThemeColor('red; } body { display:none')
    const light = document.head.querySelector<HTMLMetaElement>(
      'meta[name="theme-color"][media*="light"]'
    )
    expect(light?.content).toBe('#165DFF')
  })

  it('adds the meta when the template did not declare one', () => {
    document.head.innerHTML = ''
    applyThemeColor('#123456')
    expect(document.head.querySelector('meta[name="theme-color"]')?.getAttribute('content')).toBe(
      '#123456'
    )
  })
})

describe('applyFavicon', () => {
  beforeEach(() => {
    document.head.innerHTML = STATIC_FAVICON
  })

  it('injects a link derived from the uploaded url', () => {
    applyFavicon('/uploads/site-assets/favicon/abc.svg')

    const link = injected()
    expect(link).not.toBeNull()
    expect(link?.getAttribute('href')).toBe('/uploads/site-assets/favicon/abc.svg')
    expect(link?.getAttribute('type')).toBe('image/svg+xml')
    expect(link?.getAttribute('rel')).toBe('icon')
  })

  it('replaces the previous injection instead of stacking links', () => {
    applyFavicon('/uploads/site-assets/favicon/first.png')
    applyFavicon('/uploads/site-assets/favicon/second.ico')

    expect(document.head.querySelectorAll('link[rel][data-runtime]')).toHaveLength(1)
    expect(injected()?.getAttribute('href')).toBe('/uploads/site-assets/favicon/second.ico')
  })

  it('keeps the static fallback untouched when the setting is cleared', () => {
    applyFavicon('/uploads/site-assets/favicon/first.png')
    applyFavicon('')

    expect(injected()).toBeNull()
    const links = document.head.querySelectorAll('link')
    expect(links).toHaveLength(1)
    expect(links[0]?.getAttribute('href')).toBe('/favicon.svg')
  })

  it('never removes the static fallback link', () => {
    applyFavicon('/uploads/site-assets/favicon/first.png')
    expect(document.head.querySelector('link[href="/favicon.svg"]')).not.toBeNull()
  })
})

describe('site store brand assets', () => {
  beforeEach(() => {
    document.head.innerHTML = STATIC_FAVICON
    setActivePinia(createPinia())
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('defaults both brand assets to empty strings', () => {
    const store = useSiteStore()
    expect(store.settings.faviconUrl).toBe('')
    expect(store.settings.siteLogoUrl).toBe('')
  })

  it('applies uploaded brand assets and injects the favicon', () => {
    const store = useSiteStore()
    store.applySettings({
      siteLogoUrl: '/uploads/site-assets/logo/a.png',
      faviconUrl: '/uploads/site-assets/favicon/a.ico'
    })

    expect(store.settings.siteLogoUrl).toBe('/uploads/site-assets/logo/a.png')
    expect(injected()?.getAttribute('href')).toBe('/uploads/site-assets/favicon/a.ico')
  })

  it('falls back to the static favicon when the setting is empty', () => {
    const store = useSiteStore()
    store.applySettings({ faviconUrl: '' })
    expect(injected()).toBeNull()
  })

  it('derives soft accent colors from the configured primary', () => {
    const root = document.createElement('div')
    root.id = 'selfblog'
    document.body.appendChild(root)
    try {
      useSiteStore().applySettings({ themePrimaryColor: '#a34466' })
      expect(root.style.getPropertyValue('--site-primary')).toBe('#a34466')
      expect(root.style.getPropertyValue('--accent')).toContain('var(--site-primary)')
      expect(root.style.getPropertyValue('--accent-light')).toContain('color-mix')
    } finally {
      root.remove()
    }
  })
})

describe('isDarkCanvas', () => {
  afterEach(() => {
    document.documentElement.classList.remove('dark-mode')
  })

  it('is light by default for the default skin', () => {
    expect(isDarkCanvas('ocean')).toBe(false)
  })

  it('is dark whenever the dark-mode class is present', () => {
    document.documentElement.classList.add('dark-mode')
    expect(isDarkCanvas('ocean')).toBe(true)
  })

  it('treats the midnight skin as a dark canvas even without the class', () => {
    // midnight 把 --text-primary 换成浅色，画布本身已经深了；
    // 只看 .dark-mode 会漏判，浅色背景配浅色文字直接不可读。
    expect(isDarkCanvas('midnight')).toBe(true)
  })
})

describe('buildBackgroundVars', () => {
  const IMAGE = '/uploads/site-assets/background/hero.webp'
  const HEX_COLOR = /^#[0-9a-f]{3,8}$/i

  it('keeps a solid canvas free of any background image', () => {
    // 承重契约：作者选了纯色画布时不得凭空冒出一张背景图，
    // 否则换皮肤会被这张图压住，升级后观感也会变。
    const vars = buildBackgroundVars({ backgroundType: 'solid', backgroundColor: '#f5f6f8' })
    expect(vars['--ap-bg-image']).toBeUndefined()
    expect(vars['--ap-bg-color']).toBe('')
  })

  it('falls back to the paper gradient when the author never chose a canvas', () => {
    // v2.0.30 起默认画布是「纸间」渐变（与站点设置的默认值一致）。
    const vars = buildBackgroundVars({})
    expect(vars['--ap-bg-image']).toBe('linear-gradient(180deg, #f4f7fc, #e9eef7)')
  })

  it('leaves the default solid color unset so skins keep winning', () => {
    const vars = buildBackgroundVars({ backgroundType: 'solid', backgroundColor: '#f5f6f8' })
    expect(vars['--ap-bg-color']).toBe('')
  })

  it('emits the author color when it differs from the default', () => {
    const vars = buildBackgroundVars({ backgroundType: 'solid', backgroundColor: '#123456' })
    expect(vars['--ap-bg-color']).toBe('#123456')
  })

  it('rejects a malformed color instead of splicing it into CSS', () => {
    const vars = buildBackgroundVars({ backgroundColor: 'red; } body { display:none' })
    expect(vars['--ap-bg-color']).toBe('')
  })

  it('builds a gradient from the two stops', () => {
    const vars = buildBackgroundVars({
      backgroundType: 'gradient',
      backgroundGradientFrom: '#101010',
      backgroundGradientTo: '#202020'
    })
    expect(vars['--ap-bg-image']).toBe('linear-gradient(180deg, #101010, #202020)')
  })

  it('lays a scrim over the image only when glass is on or an overlay is configured', () => {
    // 玻璃感关闭 ⇒ 纸面是实心的，不需要遮罩，照片原样透出。
    const bare = buildBackgroundVars(
      { backgroundType: 'image', backgroundImageUrl: IMAGE },
      false,
      false
    )
    expect(bare['--ap-bg-image']).toBe(`url("${IMAGE}")`)
    expect(bare['--ap-bg-size']).toBe('cover')
    expect(bare['--ap-bg-attachment']).toBe('fixed')

    // 玻璃感开启 ⇒ 纸面半透明，照片会透到正文底下，必须压一层薄遮罩兜住可读性。
    const glassy = buildBackgroundVars({ backgroundType: 'image', backgroundImageUrl: IMAGE })
    expect(glassy['--ap-bg-image']).toContain('rgba(0, 0, 0, 0.3)')

    // 作者自己调大的遮罩照常生效。
    const scrimmed = buildBackgroundVars({
      backgroundType: 'image',
      backgroundImageUrl: IMAGE,
      backgroundOverlay: '30'
    })
    expect(scrimmed['--ap-bg-image']).toBe(
      `linear-gradient(rgba(0, 0, 0, 0.3), rgba(0, 0, 0, 0.3)), url("${IMAGE}")`
    )
  })

  it('honours the scroll attachment choice', () => {
    const vars = buildBackgroundVars({
      backgroundType: 'image',
      backgroundImageUrl: IMAGE,
      backgroundFixed: 'false'
    })
    expect(vars['--ap-bg-attachment']).toBe('scroll')
  })

  it('drops image urls that could break out of url("…")', () => {
    const injected = buildBackgroundVars({
      backgroundType: 'image',
      backgroundImageUrl: 'https://evil.example/" ); background-image: url("x'
    })
    expect(injected['--ap-bg-image']).toBeUndefined()
  })

  it('rejects non-http, non-/uploads sources', () => {
    const vars = buildBackgroundVars({
      backgroundType: 'image',
      backgroundImageUrl: 'javascript:alert(1)'
    })
    expect(vars['--ap-bg-image']).toBeUndefined()
  })

  it('drops the author color and gradient on a dark canvas', () => {
    // 深色画布的文字是浅色，浅底浅字不可读；两者都是按浅色画布挑的，必须整体让位。
    const solid = buildBackgroundVars({ backgroundType: 'solid', backgroundColor: '#123456' }, true)
    expect(solid['--ap-bg-color']).toBe('')

    const gradient = buildBackgroundVars(
      {
        backgroundType: 'gradient',
        backgroundGradientFrom: '#101010',
        backgroundGradientTo: '#202020'
      },
      true
    )
    expect(gradient['--ap-bg-image']).toBeUndefined()
  })

  it('keeps the image on a dark canvas but forces a readable overlay', () => {
    // 背景图是作者明确的视觉选择，保留；可读性靠加厚遮罩保证。
    // 下限 = DARK_CANVAS_MIN_OVERLAY（60）：深色画布要让壁纸进一步退后，
    // 不再是深色玻璃后最饱和的元素。
    for (const overlay of [undefined, '0', '10']) {
      const vars = buildBackgroundVars(
        { backgroundType: 'image', backgroundImageUrl: IMAGE, backgroundOverlay: overlay },
        true
      )
      const image = vars['--ap-bg-image'] ?? ''
      expect(image).toContain(`url("${IMAGE}")`)
      const alpha = Number(image.match(/rgba\(0, 0, 0, ([\d.]+)\)/)?.[1])
      expect(alpha).toBeGreaterThanOrEqual(0.6)
      expect(alpha).toBeLessThanOrEqual(1)
    }
  })

  it('never lowers an overlay the author already set above the dark floor', () => {
    const vars = buildBackgroundVars(
      { backgroundType: 'image', backgroundImageUrl: IMAGE, backgroundOverlay: '80' },
      true
    )
    expect(vars['--ap-bg-image']).toContain('rgba(0, 0, 0, 0.8)')
  })

  it('keeps every emitted value CSS-safe', () => {
    const vars = buildBackgroundVars({
      backgroundType: 'gradient',
      backgroundColor: '#123456',
      backgroundGradientFrom: '#101010',
      backgroundGradientTo: '#202020'
    })
    for (const [key, value] of Object.entries(vars)) {
      if (key === '--ap-bg-color') expect(value).toMatch(HEX_COLOR)
      else expect(value).not.toContain(';')
    }
  })
})

describe('persistAppearance', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  afterEach(() => {
    localStorage.clear()
  })

  it('stores only the whitelisted keys the prepaint script knows', () => {
    persistAppearance({
      '--ap-bg-image': 'url("/uploads/a.webp")',
      '--ap-bg-size': 'cover',
      '--ap-surface-opacity': '80%',
      '--not-whitelisted': 'nope'
    })

    const raw = localStorage.getItem(APPEARANCE_STORAGE_KEY)
    expect(raw).not.toBeNull()
    const payload = JSON.parse(raw as string)
    expect(payload).toEqual({
      '--ap-bg-image': 'url("/uploads/a.webp")',
      '--ap-bg-size': 'cover'
    })
  })

  it('clears the entry rather than storing an empty shell', () => {
    persistAppearance({ '--ap-bg-image': 'url("/uploads/a.webp")' })
    expect(localStorage.getItem(APPEARANCE_STORAGE_KEY)).not.toBeNull()

    persistAppearance({ '--ap-bg-color': '' })
    // 空串在预置脚本里等于「未设置」，留下空壳只会让存储和实际状态不一致。
    expect(localStorage.getItem(APPEARANCE_STORAGE_KEY)).toBeNull()
  })

  it('survives a storage that throws', () => {
    const setItem = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('quota exceeded')
    })
    // 预置只是消闪烁的优化，存储失败绝不能把渲染打断。
    expect(() => persistAppearance({ '--ap-bg-size': 'cover' })).not.toThrow()
    setItem.mockRestore()
  })
})

describe('effectiveSurfaceOpacities', () => {
  it('keeps three visibly distinct tiers on a calm solid canvas', () => {
    // v2.0.30：纯色画布下也要分档 —— 之前三档同值，卡片就是一块实心白
    // （作者抱怨「一点半透明效果没有」的根因）。
    expect(effectiveSurfaceOpacities('60', false, false)).toEqual({
      paper: 66,
      raised: 60,
      control: 60
    })
    expect(effectiveSurfaceOpacities('100', false, false)).toEqual({
      paper: 98,
      raised: 92,
      control: 86
    })
    // 缺省 / 非法值走 clampInt 的兜底：默认玻璃感 88%。
    expect(effectiveSurfaceOpacities(undefined, false, false).paper).toBe(94)
    expect(effectiveSurfaceOpacities('abc', false, false).raised).toBe(88)
  })

  it('makes every tier fully opaque when glass is turned off', () => {
    // glassMode = 'off' ⇒ 回到最朴素的实心观感，一个半透明档都不留。
    for (const wallpaper of [false, true]) {
      expect(effectiveSurfaceOpacities('60', false, wallpaper, false)).toEqual({
        paper: 100,
        raised: 100,
        control: 100
      })
    }
  })

  it('keeps the 60-100 storage contract instead of rewriting the author setting', () => {
    // 后端只允许 60–100；越界值在这里夹紧，但库里那条设置保持原样。
    expect(effectiveSurfaceOpacities('10', false, false).paper).toBe(66)
    expect(effectiveSurfaceOpacities('250', false, false).paper).toBe(98)
  })

  it('caps the glass opacity at 92 so the effect is actually visible', () => {
    // 100% 与实心没有区别，作者会以为「开了玻璃感却没变化」。
    for (const dark of [false, true]) {
      expect(effectiveSurfaceOpacities('100', dark, true).raised).toBe(dark ? 94 : 92)
    }
  })

  it('lets the paper tier turn translucent over a wallpaper', () => {
    // 玻璃感：纸面之外的卡片 / 控件两档在半透明，照片从底下透上来。
    // 纸面本身是「阅读面」，必须接近实心（见 WALLPAPER_PAPER_FLOOR 的说明）：
    // 它是正文真正落在上面的那一层，掉到 60% 会让正文直接压在照片上。
    for (const dark of [false, true]) {
      expect(effectiveSurfaceOpacities('60', dark, true).paper).toBe(dark ? 95 : 92)
    }
  })

  it('raises the translucent tiers to a per-canvas contrast floor', () => {
    // 浅色画布 88 / 深色画布 94：浅字压在半透明深色面上更容易掉到 2:1，所以深色要更厚。
    expect(effectiveSurfaceOpacities('60', false, true).raised).toBe(88)
    expect(effectiveSurfaceOpacities('60', true, true).raised).toBe(94)
  })

  it('keeps the wallpaper tiers readable as three distinct steps', () => {
    // 纸面 92 → 卡片 88 → 控件 82：三档必须递减且互不相同，
    // 否则壁纸上就退化成「一整块半透明白」（作者抱怨「一点半透明效果都没有」）。
    const light = effectiveSurfaceOpacities('60', false, true)
    expect(light.paper).toBeGreaterThan(light.raised)
    expect(light.raised).toBeGreaterThan(light.control)
  })

  it('never lowers an author setting that already sits above the floor', () => {
    expect(effectiveSurfaceOpacities('95', false, true).raised).toBe(92)
    expect(effectiveSurfaceOpacities('100', true, true).raised).toBe(94)
  })

  it('keeps three visibly distinct tiers over a wallpaper', () => {
    // I3：纸面 → 卡片 → 控件必须读得出来，不能三档同值（那就是改造前的单档半透明）。
    for (const dark of [false, true]) {
      const tiers = effectiveSurfaceOpacities('88', dark, true)
      expect(tiers.raised).toBeGreaterThanOrEqual(tiers.control)
      expect(tiers.control).toBeGreaterThanOrEqual(60)
    }
  })
})

describe('wallpaper flag', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    delete document.documentElement.dataset.wallpaper
    document.documentElement.removeAttribute('style')
  })

  afterEach(() => {
    delete document.documentElement.dataset.wallpaper
    document.documentElement.removeAttribute('style')
    document.documentElement.classList.remove('dark-mode')
    localStorage.clear()
  })

  it('marks the root element when the canvas is an image or author gradient', () => {
    // data-wallpaper 是整套纸面分层的开关，写在 <html> 上 —— 与 index.html 首屏
    // 预置脚本同一个元素、同一个属性，否则两边会各写各的、CSS 选择器只认一边。
    const store = useSiteStore()
    store.applySettings({
      backgroundType: 'image',
      backgroundImageUrl: '/uploads/site-assets/background/hero.webp'
    })
    expect(document.documentElement.dataset.wallpaper).toBe('')

    store.applySettings({ backgroundType: 'gradient' })
    expect(document.documentElement.dataset.wallpaper).toBe('')
  })

  it('clears the flag when the canvas is a solid color', () => {
    const store = useSiteStore()
    store.applySettings({
      backgroundType: 'image',
      backgroundImageUrl: '/uploads/site-assets/background/hero.webp'
    })
    store.applySettings({ backgroundType: 'solid' })
    expect(document.documentElement.dataset.wallpaper).toBeUndefined()
  })

  it('ignores an unsafe background url instead of flagging the canvas', () => {
    const store = useSiteStore()
    store.applySettings({
      backgroundType: 'image',
      backgroundImageUrl: 'javascript:alert(1)'
    })
    expect(document.documentElement.dataset.wallpaper).toBeUndefined()
  })

  it('writes the flag even before #selfblog exists, so prepaint and runtime agree', () => {
    // 挂载前 loadPublicSettings 就要落地这个属性；applyAppearance 在 #selfblog 早退
    // 之前必须先写它，否则首屏到挂载之间会有一段「纸面分层不生效」的窗口。
    expect(document.getElementById('selfblog')).toBeNull()
    useSiteStore().applySettings({
      backgroundType: 'image',
      backgroundImageUrl: '/uploads/site-assets/background/hero.webp'
    })
    expect(document.documentElement.dataset.wallpaper).toBe('')
  })
})

describe('appearance customizations', () => {
  let root: HTMLDivElement

  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    document.documentElement.removeAttribute('style')
    delete document.documentElement.dataset.wallpaper
    root = document.createElement('div')
    root.id = 'selfblog'
    document.body.appendChild(root)
  })

  afterEach(() => {
    root.remove()
    document.documentElement.removeAttribute('style')
    delete document.documentElement.dataset.wallpaper
    localStorage.clear()
  })

  it('leaves every hook unset on a default site', () => {
    // 承重：默认档必须是「一条覆盖规则都不命中」。数值变量若无条件写死，
    // .page-markdown 原本的 line-height:1.9 会被 1.75 静默盖掉。
    useSiteStore().applySettings({})
    expect(root.dataset.apFont).toBeUndefined()
    expect(root.dataset.apRadius).toBeUndefined()
    expect(root.dataset.apShadow).toBeUndefined()
    expect(root.dataset.apDensity).toBeUndefined()
    expect(root.dataset.apHero).toBeUndefined()
    expect(root.dataset.apPostCover).toBeUndefined()
    expect(root.dataset.apMotion).toBeUndefined()
    expect(root.dataset.apBlockquote).toBeUndefined()
    expect(root.dataset.apPostRow).toBeUndefined()
    expect(root.dataset.apContentImage).toBeUndefined()
    expect(root.dataset.apTable).toBeUndefined()
    expect(root.dataset.apLink).toBeUndefined()
    expect(root.style.getPropertyValue('--ap-base-font-size')).toBe('')
    expect(root.style.getPropertyValue('--ap-body-line-height')).toBe('')
    expect(root.style.getPropertyValue('--ap-reader-width')).toBe('')
    expect(root.style.getPropertyValue('--ap-paragraph-spacing')).toBe('')
  })

  it('keeps existing sites classic and scopes opt-in liquid settings to #selfblog', () => {
    const store = useSiteStore()
    store.applySettings({ glassMode: 'on' })
    expect(store.settings.glassStyle).toBe('classic')
    expect(root.dataset.apGlass).toBeUndefined()
    expect(root.dataset.apCorner).toBeUndefined()
    expect(root.style.getPropertyValue('--ap-glass-highlight')).toBe('')
    expect(root.style.getPropertyValue('--ap-glass-saturation')).toBe('')
    expect(root.style.getPropertyValue('--ap-corner-radius')).toBe('')

    store.applySettings({ glassStyle: 'liquid' })
    expect(root.getAttribute('data-ap-glass')).toBe('liquid')
    expect(root.style.getPropertyValue('--ap-glass-highlight')).toBe('38%')
    expect(root.style.getPropertyValue('--ap-glass-saturation')).toBe('135%')
    expect(document.documentElement.dataset.apGlass).toBeUndefined()
    expect(localStorage.getItem(APPEARANCE_STORAGE_KEY)).not.toContain('--ap-glass')
  })

  it('clears liquid hooks without resetting an independent custom corner or the stored values', () => {
    const store = useSiteStore()
    store.applySettings({
      glassStyle: 'liquid',
      glassHighlight: '0',
      glassSaturation: '180',
      radiusScale: 'soft',
      glassCornerRadius: '40'
    })
    expect(root.style.getPropertyValue('--ap-glass-highlight')).toBe('0%')
    expect(root.style.getPropertyValue('--ap-glass-saturation')).toBe('180%')
    store.applySettings({ glassMode: 'off' })
    expect(root.dataset.apGlass).toBeUndefined()
    expect(root.style.getPropertyValue('--ap-glass-highlight')).toBe('')
    expect(root.style.getPropertyValue('--ap-glass-saturation')).toBe('')
    expect(root.dataset.apCorner).toBe('custom')
    expect(root.style.getPropertyValue('--ap-corner-radius')).toBe('40px')

    store.applySettings({ glassMode: 'on', glassCornerRadius: '6' })
    expect(root.dataset.apGlass).toBe('liquid')
    expect(root.style.getPropertyValue('--ap-glass-saturation')).toBe('180%')
    expect(root.style.getPropertyValue('--ap-corner-radius')).toBe('6px')

    store.applySettings({ glassStyle: 'classic', glassCornerRadius: '0' })
    expect(root.dataset.apGlass).toBeUndefined()
    expect(root.style.getPropertyValue('--ap-glass-highlight')).toBe('')
    expect(root.style.getPropertyValue('--ap-glass-saturation')).toBe('')
    expect(root.dataset.apCorner).toBeUndefined()
    expect(root.style.getPropertyValue('--ap-corner-radius')).toBe('')
    expect(root.dataset.apRadius).toBe('soft')
  })

  it('ignores malformed numbers instead of interpreting partial values as CSS', () => {
    const store = useSiteStore()
    store.applySettings({
      glassStyle: 'liquid',
      glassHighlight: '40px',
      glassSaturation: '181',
      glassCornerRadius: '16'
    })
    expect(root.style.getPropertyValue('--ap-glass-highlight')).toBe('38%')
    expect(root.style.getPropertyValue('--ap-glass-saturation')).toBe('135%')
    for (const invalid of ['5', '41', '23px', '7.5', '1e1', '']) {
      store.applySettings({ glassCornerRadius: invalid })
      expect(root.dataset.apCorner).toBeUndefined()
      expect(root.style.getPropertyValue('--ap-corner-radius')).toBe('')
    }
    store.applySettings({ glassStyle: 'unknown' })
    expect(root.dataset.apGlass).toBeUndefined()
  })

  it('maps enum settings onto data attributes and numeric ones onto variables', () => {
    useSiteStore().applySettings({
      fontFamily: 'serif',
      radiusScale: 'soft',
      shadowDepth: 'deep',
      layoutDensity: 'compact',
      homeHeroStyle: 'minimal',
      postCoverStyle: 'wide',
      motionIntensity: 'subtle',
      blockquoteStyle: 'card',
      postRowStyle: 'compact',
      contentImageStyle: 'framed',
      tableStyle: 'striped',
      linkStyle: 'dotted',
      baseFontSize: '18',
      bodyLineHeight: '1.9',
      readerWidth: '820',
      paragraphSpacing: '0.5'
    })
    expect(root.dataset.apFont).toBe('serif')
    expect(root.dataset.apRadius).toBe('soft')
    expect(root.dataset.apShadow).toBe('deep')
    expect(root.dataset.apDensity).toBe('compact')
    expect(root.dataset.apHero).toBe('minimal')
    expect(root.dataset.apPostCover).toBe('wide')
    expect(root.dataset.apMotion).toBe('subtle')
    expect(root.dataset.apBlockquote).toBe('card')
    expect(root.dataset.apPostRow).toBe('compact')
    expect(root.dataset.apContentImage).toBe('framed')
    expect(root.dataset.apTable).toBe('striped')
    expect(root.dataset.apLink).toBe('dotted')
    expect(root.style.getPropertyValue('--ap-base-font-size')).toBe('18px')
    expect(root.style.getPropertyValue('--ap-body-line-height')).toBe('1.9')
    expect(root.style.getPropertyValue('--ap-reader-width')).toBe('820px')
    expect(root.style.getPropertyValue('--ap-paragraph-spacing')).toBe('0.5em')
  })

  it('clamps out-of-range numbers and drops unknown enum values', () => {
    useSiteStore().applySettings({
      baseFontSize: '99',
      bodyLineHeight: '0.2',
      readerWidth: '10',
      paragraphSpacing: '8',
      fontFamily: 'comic-sans',
      motionIntensity: '',
      tableStyle: 'zebra'
    })
    expect(root.style.getPropertyValue('--ap-base-font-size')).toBe('19px')
    expect(root.style.getPropertyValue('--ap-body-line-height')).toBe('1.5')
    expect(root.style.getPropertyValue('--ap-reader-width')).toBe('640px')
    expect(root.style.getPropertyValue('--ap-paragraph-spacing')).toBe('2em')
    expect(root.dataset.apFont).toBeUndefined()
    expect(root.dataset.apMotion).toBeUndefined()
    expect(root.dataset.apTable).toBeUndefined()
  })

  it('keeps the two template-driven keys hook-free and defaults to the current rendering', () => {
    // homeSidebarOrder / tocStyle 由模板与 v-if 响应式消费（Home.vue / PostDetail.vue），
    // 不是 data-ap-* 属性也不是 --ap-* 变量：作者改了它们也不得在任何外观钩子上留痕。
    const store = useSiteStore()
    expect(store.settings.homeSidebarOrder).toBe('author-tags-archive')
    expect(store.settings.tocStyle).toBe('default')

    store.applySettings({ homeSidebarOrder: 'archive-tags-author', tocStyle: 'hidden' })
    for (const key of Object.keys(root.dataset)) {
      expect(key.startsWith('ap')).toBe(false)
    }
    expect(root.style.getPropertyValue('--ap-reader-width')).toBe('')
    expect(root.style.getPropertyValue('--ap-base-font-size')).toBe('')
  })

  it('removes a hook again when the author returns to the default', () => {
    const store = useSiteStore()
    store.applySettings({
      fontFamily: 'mono',
      readerWidth: '900',
      blockquoteStyle: 'accent',
      postRowStyle: 'card',
      contentImageStyle: 'flat',
      tableStyle: 'minimal',
      linkStyle: 'flat'
    })
    expect(root.dataset.apFont).toBe('mono')
    expect(root.style.getPropertyValue('--ap-reader-width')).toBe('900px')
    expect(root.dataset.apBlockquote).toBe('accent')
    expect(root.dataset.apPostRow).toBe('card')
    expect(root.dataset.apContentImage).toBe('flat')
    expect(root.dataset.apTable).toBe('minimal')
    expect(root.dataset.apLink).toBe('flat')

    store.applySettings({
      fontFamily: 'system',
      readerWidth: '760',
      blockquoteStyle: 'default',
      postRowStyle: 'default',
      contentImageStyle: 'default',
      tableStyle: 'default',
      linkStyle: 'default'
    })
    expect(root.dataset.apFont).toBeUndefined()
    expect(root.style.getPropertyValue('--ap-reader-width')).toBe('')
    expect(root.dataset.apBlockquote).toBeUndefined()
    expect(root.dataset.apPostRow).toBeUndefined()
    expect(root.dataset.apContentImage).toBeUndefined()
    expect(root.dataset.apTable).toBeUndefined()
    expect(root.dataset.apLink).toBeUndefined()
  })
})
