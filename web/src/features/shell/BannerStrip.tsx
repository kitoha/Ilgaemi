import { useBanners, type BannerTone } from './banners'
import { CloseIcon, InfoIcon, WarningIcon } from './icons'
import styles from './BannerStrip.module.css'

function ToneIcon({ tone }: { tone: BannerTone }) {
  return tone === 'info' ? <InfoIcon /> : <WarningIcon />
}

export function BannerStrip() {
  const { banners, dismiss } = useBanners()
  return (
    <div className={styles.strip} role="region" aria-label="알림" aria-live="polite">
      {banners.map((banner) => (
        <div key={banner.id} className={styles.banner} data-tone={banner.tone}>
          <span className={styles.icon}>
            <ToneIcon tone={banner.tone} />
          </span>
          <p className={styles.message}>{banner.message}</p>
          {banner.action ? (
            <button type="button" className={styles.action} onClick={banner.action.onAction}>
              {banner.action.label}
            </button>
          ) : null}
          {banner.dismissible === false ? null : (
            <button type="button" className={styles.close} aria-label="알림 닫기" onClick={() => dismiss(banner.id)}>
              <CloseIcon />
            </button>
          )}
        </div>
      ))}
    </div>
  )
}
