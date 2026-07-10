import type { InputHTMLAttributes } from 'react'
import { cx } from './cx'

type CheckboxProps = Omit<InputHTMLAttributes<HTMLInputElement>, 'type'>

/** 체크박스 20px — checked 라임 채움 + on-lime 체크, unchecked ghost 1.5px 테두리. */
export function Checkbox({ className, ...rest }: CheckboxProps) {
  return (
    <span className={cx('relative inline-flex h-5 w-5 shrink-0', className)}>
      <input
        type="checkbox"
        className="peer absolute inset-0 cursor-pointer appearance-none rounded-tag border-[1.5px] border-ghost transition duration-150 checked:border-transparent checked:bg-lime disabled:pointer-events-none disabled:opacity-35"
        {...rest}
      />
      <svg
        viewBox="0 0 24 24"
        fill="none"
        stroke="var(--color-on-lime)"
        strokeWidth="3"
        strokeLinecap="round"
        strokeLinejoin="round"
        className="pointer-events-none absolute inset-0 m-auto h-3.5 w-3.5 opacity-0 transition-opacity duration-150 peer-checked:opacity-100"
      >
        <path d="M20 6 9 17l-5-5" />
      </svg>
    </span>
  )
}
