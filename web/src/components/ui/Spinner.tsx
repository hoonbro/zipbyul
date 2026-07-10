import { cx } from './cx'

/** 스피너 zb-spin 1.1s — 트랙은 본색 30% 알파 (팔레트 §10). */
export function Spinner({ className }: { className?: string }) {
  return (
    <span
      role="status"
      aria-label="불러오는 중"
      className={cx('inline-block h-5 w-5 animate-spin rounded-full border-2 border-lime/30 border-t-lime', className)}
    />
  )
}
