import React, { useState, useEffect } from 'react';
import { WifiHigh, BatteryFull, CellSignalFull } from '@phosphor-icons/react';

export default function AndroidStatusBar() {
  const [time, setTime] = useState('');

  useEffect(() => {
    const updateTime = () => {
      const now = new Date();
      setTime(now.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false }));
    };
    updateTime();
    const interval = setInterval(updateTime, 1000);
    return () => clearInterval(interval);
  }, []);

  return (
    <div className="horizon-status-bar">
      <div className="horizon-status-left">
        <span>{time || '9:41'}</span>
      </div>
      <div className="horizon-status-right">
        <CellSignalFull size={13} weight="fill" />
        <WifiHigh size={13} weight="bold" />
        <BatteryFull size={15} weight="fill" />
      </div>
    </div>
  );
}
