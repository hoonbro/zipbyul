import { cx } from './cx'

interface ToggleProps {
  checked: boolean
  onChange: (checked: boolean) => void
  disabled?: boolean
  'aria-label'?: string
  className?: string
}

/** 스위치 38×22 — ON 라임 트랙+on-lime 노브, OFF surface-2+faint 노브. */
export function Toggle({ checked, onChange, disabled, className, ...aria }: ToggleProps) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={cx(
        'relative h-[22px] w-[38px] shrink-0 rounded-full transition duration-150 disabled:pointer-events-none disabled:opacity-35',
        checked ? 'bg-lime' : 'border border-line-input bg-surface-2',
        className,
      )}
      {...aria}
    >
      <span
        className={cx(
          'absolute top-1/2 h-[18px] w-[18px] -translate-y-1/2 rounded-full transition-transform duration-150',
          checked ? 'left-0.5 translate-x-4 bg-on-lime' : 'left-0.5 bg-faint',
        )}
      />
    </button>
  )
}
