import type { ButtonHTMLAttributes } from 'react'
import { cx } from './cx'

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: 'primary' | 'secondary'
  /** cta = 전체폭 주요 버튼 h52·radius14·15px (목업 CTA 규격) */
  size?: 'md' | 'cta'
}

export function Button({ variant = 'primary', size = 'md', className, type = 'button', ...rest }: ButtonProps) {
  return (
    <button
      type={type}
      className={cx(
        'inline-flex items-center justify-center gap-1.5 px-4 font-extrabold transition duration-150 active:scale-[.97] disabled:pointer-events-none disabled:opacity-35',
        size === 'cta' ? 'h-[52px] rounded-[14px] text-[15px]' : 'h-10 rounded-btn text-[13px]',
        variant === 'primary'
          ? 'bg-lime text-on-lime hover:bg-lime-hi active:bg-lime-lo'
          : 'border border-line-input bg-surface-2 text-ink hover:bg-surface-3',
        className,
      )}
      {...rest}
    />
  )
}
