import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useLive, useLiveInterval } from '../app/live'
import { api } from './index'

export const keys = {
  stats: ['stats'] as const,
  payments: (limit: number) => ['payments', limit] as const,
  payment: (id: string) => ['payment', id] as const,
  accounts: ['accounts'] as const,
  account: (id: string) => ['account', id] as const,
  ledger: (id: string) => ['ledger', id] as const,
  issuer: ['issuer'] as const,
  counters: ['counters'] as const,
}

export const useStats = () =>
  useQuery({ queryKey: keys.stats, queryFn: api.stats, refetchInterval: useLiveInterval(3000) })

export const usePayments = (limit = 50) =>
  useQuery({ queryKey: keys.payments(limit), queryFn: () => api.listPayments(limit), refetchInterval: useLiveInterval(3000) })

/** Polls every second while the payment is settling; stops on any other status. */
export function usePayment(id: string) {
  const { live } = useLive()
  return useQuery({
    queryKey: keys.payment(id),
    queryFn: () => api.getPayment(id),
    refetchInterval: (query) => (live && query.state.data?.payment.status === 'CAPTURED' ? 1000 : false),
  })
}

export const useAccounts = () =>
  useQuery({ queryKey: keys.accounts, queryFn: api.listAccounts, refetchInterval: useLiveInterval(5000) })

export const useAccount = (id: string) =>
  useQuery({ queryKey: keys.account(id), queryFn: () => api.getAccount(id), refetchInterval: useLiveInterval(5000) })

export const useLedger = (id: string | undefined) =>
  useQuery({
    queryKey: keys.ledger(id ?? ''),
    queryFn: () => api.getLedger(id!),
    enabled: Boolean(id),
    refetchInterval: useLiveInterval(5000),
  })

export const useIssuer = () =>
  useQuery({ queryKey: keys.issuer, queryFn: api.getIssuer, refetchInterval: useLiveInterval(2000) })

/** After any money move, everything derived from the ledger is stale. */
export function useRefreshLedger() {
  const client = useQueryClient()
  return () => client.invalidateQueries()
}
