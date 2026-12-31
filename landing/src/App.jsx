import { useEffect, useState } from 'react';
import { MotionConfig } from 'framer-motion';
import Navbar from './components/Navbar';
import HeroFilm from './components/HeroFilm';
import EcosystemSection from './components/EcosystemSection';
import HowItWorksSection from './components/HowItWorksSection';
import BrandCraftSection from './components/BrandCraftSection';
import PrivacySection from './components/PrivacySection';
import PlansSection from './components/PlansSection';
import DownloadSection from './components/DownloadSection';
import Footer from './components/Footer';
import { useLatestRelease } from './hooks/useLatestRelease';

function readInitialTheme() {
  try {
    return localStorage.getItem('mimore-theme') === 'dark';
  } catch {
    return false;
  }
}

export default function App() {
  // Default to Sunlit Stationery Light (#F3F0E9) so Mimore-Launch-Video.mp4 blends seamlessly.
  const [isDark, setIsDark] = useState(readInitialTheme);
  const { release, live } = useLatestRelease();

  useEffect(() => {
    const root = document.documentElement;
    if (isDark) {
      root.classList.add('dark');
    } else {
      root.classList.remove('dark');
    }
    try {
      localStorage.setItem('mimore-theme', isDark ? 'dark' : 'light');
    } catch {
      // Ignore storage errors in private browsing.
    }
  }, [isDark]);

  return (
    <MotionConfig reducedMotion="user">
      <div className="min-h-screen overflow-x-clip">
        <Navbar
          isDark={isDark}
          onToggleTheme={() => setIsDark((prev) => !prev)}
          release={release}
        />
        <main>
          <HeroFilm release={release} liveVersion={live} />
          <EcosystemSection />
          <HowItWorksSection />
          <BrandCraftSection />
          <PrivacySection />
          <PlansSection />
          <DownloadSection release={release} liveVersion={live} />
        </main>
        <Footer release={release} />
      </div>
    </MotionConfig>
  );
}
