import type { ButtonHTMLAttributes } from 'react'
import { cx } from './cx'

interface FilterChipProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  selected?: boolean
}

export function FilterChip({ selected = false, className, type = 'button', ...rest }: FilterChipProps) {
  return (
    <button
      type={type}
      aria-pressed={selected}
      className={cx(
        'inline-flex min-h-11 items-center gap-1 whitespace-nowrap rounded-btn border px-3.5 py-2 text-xs transition duration-150 active:scale-[.97] disabled:pointer-events-none disabled:opacity-35 lg:min-h-0',
        selected
          ? 'border-transparent bg-lime font-extrabold text-on-lime'
          : 'border-line-input bg-surface-2 font-bold text-muted hover:bg-surface-3',
        className,
      )}
      {...rest}
    />
  )
}
