import { cx } from './cx'

interface SegmentedTabsProps<T extends string> {
  options: ReadonlyArray<{ value: T; label: string }>
  value: T
  onChange: (value: T) => void
  className?: string
}

export function SegmentedTabs<T extends string>({ options, value, onChange, className }: SegmentedTabsProps<T>) {
  return (
    <div role="tablist" className={cx('flex gap-2', className)}>
      {options.map((o) => {
        const selected = o.value === value
        return (
          <button
            key={o.value}
            type="button"
            role="tab"
            aria-selected={selected}
            onClick={() => onChange(o.value)}
            className={cx(
              'inline-flex h-10 items-center justify-center rounded-btn border px-4 text-xs transition duration-150 active:scale-[.97]',
              selected
                ? 'border-transparent bg-lime font-extrabold text-on-lime'
                : 'border-line-input bg-surface-2 font-bold text-muted hover:bg-surface-3',
            )}
          >
            {o.label}
          </button>
        )
      })}
    </div>
  )
}
