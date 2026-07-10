import type { InputHTMLAttributes } from 'react'
import { cx } from './cx'

export function Input({ className, ...rest }: InputHTMLAttributes<HTMLInputElement>) {
  return (
    <input
      className={cx(
        'h-10 w-full rounded-inner border border-line-input bg-bg px-3 text-xs text-ink caret-lime outline-none transition duration-150 placeholder:text-ghost hover:border-white/18 focus:border-lime/45 focus:ring-1 focus:ring-lime/45 disabled:pointer-events-none disabled:opacity-35',
        className,
      )}
      {...rest}
    />
  )
}
