<script setup lang="ts">
import { useId } from 'vue'

// 页面编辑器与首页可同时挂载，SVG 的引用在文档内需要唯一。
const pineId = useId()
const pines = [
  [458, 239, 0.28],
  [480, 235, 0.45],
  [497, 229, 0.66],
  [512, 228, 0.4],
  [538, 218, 0.53],
  [552, 221, 0.82],
  [580, 208, 0.64],
  [600, 203, 1.03],
  [627, 194, 0.74],
  [647, 187, 1.16],
  [667, 181, 0.91],
  [690, 171, 1.35]
]
</script>

<template>
  <svg
    viewBox="0 0 700 300"
    preserveAspectRatio="xMaxYMax meet"
    aria-hidden="true"
    focusable="false"
  >
    <defs>
      <path
        :id="pineId"
        d="M0 -84 -9 -56 -5 -58 -14 -39 -8 -42 -20 -19 -13 -22 -24 -4 -2 -9 -2 5 2 5 2 -9 22 -4 14 -22 19 -19 8 -42 14 -39 5 -58 9 -56Z"
      />
    </defs>
    <circle cx="483" cy="104" r="65" fill="#ffbc7b" opacity=".15" />
    <circle cx="483" cy="104" r="46" fill="#ffb46d" />
    <g fill="none" stroke="var(--text-secondary)" stroke-width="2.3" stroke-linecap="round">
      <path d="M327 81q10 0 14 7 6-11 18-12M377 60q6 0 10 5 3-7 12-9M382 96q6 0 9 4 3-6 10-7" />
    </g>
    <path
      fill="var(--far)"
      d="M0 200 129 146 177 159 248 126 295 144 344 116 363 126 374 124 428 148 480 137 516 119 528 120 614 73 664 98 700 79V300H0Z"
    />
    <path fill="var(--mist)" d="M521 128 614 73 665 99 624 91 603 104 604 94 571 116 565 108Z" />
    <path
      fill="var(--mid)"
      d="M0 220 130 149 197 173 245 163 268 165 295 154 357 171 402 158 451 165 502 147 528 145 557 129 587 132 642 103 700 119V300H0Z"
    />
    <path fill="var(--lake)" d="M0 193H700V300H0Z" />
    <path
      fill="var(--near)"
      d="M0 156 106 137 165 152 208 157 257 177 291 174 363 192 434 197 345 205 175 211 0 239Z"
    />
    <path
      fill="var(--near)"
      d="M700 107 665 123 624 130 589 146 552 158 515 178 456 193 543 198 598 207 700 216Z"
    />
    <g fill="none" stroke="var(--mist)" stroke-width="2" stroke-linecap="round">
      <path
        d="M453 203h49m-63 6h38m-5 7h33m-65 7h18m-172 0h52m-17 9h21m-110 39h83m29-10h46m14-13h33m-115 39h77"
      />
    </g>
    <g transform="translate(392 229)">
      <path fill="var(--mist)" d="M-14-4H0v-26ZM3-4h9L3-21Z" />
      <path fill="currentColor" d="M-18-2H16l-6 5h-22Z" />
      <path fill="var(--near)" d="M-11 6h21l-3 2H-7Z" />
    </g>
    <g fill="currentColor">
      <path
        d="M334 300 388 281 464 265 437 255 480 244 443 239 494 222 536 210 555 210 605 190 633 184 700 154V300Z"
      />
      <use
        v-for="[x, y, scale] in pines"
        :key="x"
        :href="'#' + pineId"
        :transform="`translate(${x} ${y}) scale(${scale})`"
      />
    </g>
    <path d="M474 300 550 275 607 259 642 240 700 218V300Z" fill="var(--near)" opacity=".55" />
  </svg>
</template>

<style scoped>
svg {
  --mist: color-mix(in srgb, var(--surface-primary) 18%, white);
  --far: color-mix(in srgb, var(--accent) 17%, var(--surface-primary));
  --mid: color-mix(in srgb, var(--accent) 30%, var(--surface-primary));
  --near: color-mix(in srgb, var(--accent) 48%, var(--surface-primary));
  --lake: color-mix(in srgb, var(--accent) 22%, var(--surface-primary));
  color: color-mix(in srgb, var(--accent) 49%, var(--code-bg));
  background: radial-gradient(ellipse at 78% 32%, var(--accent-light), transparent 67%);
  pointer-events: none;
}
</style>
