import { cx } from './cx'

interface BaseProps {
  min: number
  max: number
  step?: number
  className?: string
  'aria-label'?: string
}

interface SingleProps extends BaseProps {
  value: number
  onChange: (value: number) => void
}

interface DualProps extends BaseProps {
  value: [number, number]
  onChange: (value: [number, number]) => void
}

/** 슬라이더 단일/이중 — 웰 surface-3, 채움 라임, 썸은 .zb-range(index.css). */
export function RangeSlider(props: SingleProps | DualProps) {
  const { min, max, step = 1, className } = props
  const dual = Array.isArray(props.value)
  const [lo, hi] = dual ? (props.value as [number, number]) : [min, props.value as number]
  const pct = (v: number) => ((v - min) / (max - min)) * 100

  return (
    <div className={cx('relative flex h-11 items-center', className)}>
      <div className="absolute inset-x-0 h-1.5 rounded-full bg-surface-3" />
      <div
        className="absolute h-1.5 rounded-full bg-lime"
        style={{ left: `${pct(lo)}%`, width: `${pct(hi) - pct(lo)}%` }}
      />
      {dual && (
        <input
          type="range"
          className="zb-range absolute inset-x-0 w-full"
          min={min}
          max={max}
          step={step}
          value={lo}
          aria-label={props['aria-label'] ? `${props['aria-label']} 최소` : undefined}
          onChange={(e) =>
            (props as DualProps).onChange([Math.min(Number(e.target.value), hi), hi])
          }
        />
      )}
      <input
        type="range"
        className="zb-range absolute inset-x-0 w-full"
        min={min}
        max={max}
        step={step}
        value={hi}
        aria-label={dual && props['aria-label'] ? `${props['aria-label']} 최대` : props['aria-label']}
        onChange={(e) => {
          const n = Number(e.target.value)
          if (dual) (props as DualProps).onChange([lo, Math.max(n, lo)])
          else (props as SingleProps).onChange(n)
        }}
      />
    </div>
  )
}
