import { createContext, useContext, useState, type ReactNode } from 'react'

const LiveContext = createContext<{ live: boolean; setLive: (live: boolean) => void }>({
  live: true,
  setLive: () => {},
})

/** "Live updates": one switch that pauses every poll in the app. */
export function LiveProvider({ children }: { children: ReactNode }) {
  const [live, setLive] = useState(true)
  return <LiveContext.Provider value={{ live, setLive }}>{children}</LiveContext.Provider>
}

export const useLive = () => useContext(LiveContext)

/** A refetch interval that stops while live updates are paused. */
export function useLiveInterval(ms: number): number | false {
  return useLive().live ? ms : false
}
