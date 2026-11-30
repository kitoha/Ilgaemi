import { StreamProvider } from './api/StreamProvider'
import { BannerProvider } from './features/shell/banners'
import { Shell } from './features/shell/Shell'

export function App() {
  return (
    <StreamProvider>
      <BannerProvider>
        <Shell />
      </BannerProvider>
    </StreamProvider>
  )
}
