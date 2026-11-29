import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { api } from '../api'
import { useAccount, useAccounts, useLedger, useRefreshLedger } from '../api/queries'
import { ApiError, type Account, type LedgerEntry } from '../api/types'
import { accountName, kindLabel } from '../components/ledger'
import { Sheet } from '../components/overlays'
import { Button, EmptyState, ErrorNotice, Field, IdText, Money, MoneyInput, Segmented, Skeleton } from '../components/ui'
import { describeError, type ErrorCopy } from '../lib/errors'
import { formatDate, formatInr, parseRupees } from '../lib/money'
import { PageHeader } from './shared'

export function Accounts() {
  const accounts = useAccounts()
  const navigate = useNavigate()
  const [creating, setCreating] = useState(false)
  const [funding, setFunding] = useState<Account | null>(null)
  const list = accounts.data ?? []
  const users = list.filter((a) => a.kind === 'USER_AVAILABLE')
  const merchants = list.filter((a) => a.kind === 'MERCHANT')
  const system = list.filter((a) => a.kind === 'EXTERNAL_CLEARING')

  if (accounts.error) {
    return (
      <div className="page">
        <PageHeader title="Accounts" />
        <ErrorNotice error={describeError(accounts.error)} action={<Button onClick={() => accounts.refetch()}>Try again</Button>} />
      </div>
    )
  }

  return (
    <div className="page">
      <PageHeader title="Accounts">
        <Button variant="primary" onClick={() => setCreating(true)}>
          Create account
        </Button>
      </PageHeader>

      <section className="panel" aria-labelledby="users-title">
        <div className="panel__head">
          <h2 id="users-title">Users</h2>
          <span className="meta">Each user has an available balance and a held balance</span>
        </div>
        {accounts.isPending ? (
          <Skeleton width="100%" height={120} />
        ) : users.length === 0 ? (
          <EmptyState text="Users pay merchants. Create one, then add test funds." action={<Button variant="primary" onClick={() => setCreating(true)}>Create account</Button>} />
        ) : (
          <table className="table table--stack">
            <thead>
              <tr>
                <th scope="col">User</th>
                <th scope="col" className="is-num">Available</th>
                <th scope="col" className="is-num">Held</th>
                <th scope="col"><span className="sr-only">Actions</span></th>
              </tr>
            </thead>
            <tbody>
              {users.map((u) => (
                <tr key={u.id} className="is-link" onClick={() => navigate(`/accounts/${u.id}`)}>
                  <td data-label="User">
                    <Link className="row-link" to={`/accounts/${u.id}`} onClick={(e) => e.stopPropagation()}>
                      {accountName(u.ownerRef)}
                    </Link>
                  </td>
                  <td data-label="Available" className="is-num"><Money paise={u.available ?? 0} /></td>
                  <td data-label="Held" className="is-num"><Money paise={u.held ?? 0} /></td>
                  <td className="is-num" onClick={(e) => e.stopPropagation()}>
                    <Button onClick={() => setFunding(u)}>Add funds</Button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>

      <div className="accounts-grid">
        <section className="panel" aria-labelledby="merchants-title">
          <div className="panel__head">
            <h2 id="merchants-title">Merchants</h2>
          </div>
          {accounts.isPending ? (
            <Skeleton width="100%" height={80} />
          ) : merchants.length === 0 ? (
            <EmptyState text="Merchants receive captured payments" action={<Button variant="primary" onClick={() => setCreating(true)}>Create account</Button>} />
          ) : (
            <table className="table table--stack">
              <thead>
                <tr>
                  <th scope="col">Merchant</th>
                  <th scope="col" className="is-num">Balance</th>
                </tr>
              </thead>
              <tbody>
                {merchants.map((m) => (
                  <tr key={m.id} className="is-link" onClick={() => navigate(`/accounts/${m.id}`)}>
                    <td data-label="Merchant">
                      <Link className="row-link" to={`/accounts/${m.id}`} onClick={(e) => e.stopPropagation()}>
                        {accountName(m.ownerRef)}
                      </Link>
                    </td>
                    <td data-label="Balance" className="is-num"><Money paise={m.balanceMinor ?? 0} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>

        <section className="panel" aria-labelledby="system-title">
          <div className="panel__head">
            <h2 id="system-title">Money in</h2>
          </div>
          <p className="muted">
            Money enters PayLedger through Add funds. This account goes negative by exactly what users and merchants hold, so
            every balance added together is ₹0.00.
          </p>
          {system.map((s) => (
            <p key={s.id} className="system-balance">
              <Link className="place-link" to={`/accounts/${s.id}`}>
                Money in account ({s.currency})
              </Link>
              <Money paise={s.balanceMinor ?? 0} size="figure" />
            </p>
          ))}
        </section>
      </div>

      <CreateAccountSheet open={creating} onClose={() => setCreating(false)} />
      <FundSheet account={funding} onClose={() => setFunding(null)} />
    </div>
  )
}

function CreateAccountSheet({ open, onClose }: { open: boolean; onClose: () => void }) {
  const refresh = useRefreshLedger()
  const [kind, setKind] = useState<'USER_AVAILABLE' | 'MERCHANT'>('USER_AVAILABLE')
  const [owner, setOwner] = useState('')
  const [error, setError] = useState<string | undefined>()
  const [failure, setFailure] = useState<ErrorCopy | null>(null)
  const [pending, setPending] = useState(false)

  function close() {
    setKind('USER_AVAILABLE')
    setOwner('')
    setError(undefined)
    setFailure(null)
    onClose()
  }

  async function submit() {
    if (!owner.trim()) return setError(kind === 'MERCHANT' ? 'Enter the merchant name' : 'Enter a name or handle for the user')
    setPending(true)
    setFailure(null)
    try {
      await api.createAccount({ ownerRef: owner.trim(), kind, currency: 'INR' })
      await refresh()
      close()
    } catch (e) {
      if (e instanceof ApiError && e.code === 'ACCOUNT_ALREADY_EXISTS') setError('That name is taken. Use a different one.')
      else setFailure(describeError(e))
    } finally {
      setPending(false)
    }
  }

  return (
    <Sheet
      open={open}
      title="Create account"
      onClose={close}
      dirty={owner.trim() !== ''}
      footer={(requestClose) => (
        <>
          <Button onClick={requestClose}>Cancel</Button>
          <Button variant="primary" loading={pending} onClick={submit}>
            Create account
          </Button>
        </>
      )}
    >
      <Segmented
        legend="Type"
        value={kind}
        onChange={setKind}
        options={[
          { value: 'USER_AVAILABLE', label: 'User' },
          { value: 'MERCHANT', label: 'Merchant' },
        ]}
      />
      <Field
        id="ca-owner"
        label={kind === 'MERCHANT' ? 'Merchant name' : 'Name or handle'}
        error={error}
        hint={kind === 'MERCHANT' ? 'Shown on payments, like Kettle Street Café' : 'Unique per user, like asha.kapoor'}
      >
        <input
          id="ca-owner"
          className="input"
          value={owner}
          aria-invalid={Boolean(error) || undefined}
          aria-describedby="ca-owner-message"
          onChange={(e) => {
            setOwner(e.target.value)
            setError(undefined)
          }}
        />
      </Field>
      <div className="field">
        <span className="field__label">Currency</span>
        <span className="field__static">INR</span>
      </div>
      {kind === 'USER_AVAILABLE' && <p className="meta">Creates the user's available and held accounts together.</p>}
      {failure && <ErrorNotice error={failure} />}
    </Sheet>
  )
}

function FundSheet({ account, onClose }: { account: Account | null; onClose: () => void }) {
  const refresh = useRefreshLedger()
  const [amount, setAmount] = useState('')
  const [error, setError] = useState<string | undefined>()
  const [failure, setFailure] = useState<ErrorCopy | null>(null)
  const [pending, setPending] = useState(false)
  const parsed = parseRupees(amount)

  function close() {
    setAmount('')
    setError(undefined)
    setFailure(null)
    onClose()
  }

  async function submit() {
    if (!parsed.ok) return setError(parsed.error)
    setPending(true)
    setFailure(null)
    try {
      await api.fund(account!.id, parsed.paise)
      await refresh()
      close()
    } catch (e) {
      setFailure(describeError(e))
    } finally {
      setPending(false)
    }
  }

  return (
    <Sheet
      open={account !== null}
      title="Add funds"
      onClose={close}
      dirty={amount !== ''}
      footer={(requestClose) => (
        <>
          <Button onClick={requestClose}>Cancel</Button>
          <Button variant="primary" loading={pending} onClick={submit}>
            {parsed.ok ? `Add ${formatInr(parsed.paise)}` : 'Add funds'}
          </Button>
        </>
      )}
    >
      <div className="field">
        <span className="field__label">User</span>
        <span className="field__static">{accountName(account?.ownerRef)}</span>
        <span className="meta">{formatInr(account?.available ?? 0)} available now</span>
      </div>
      <Field id="fund-amount" label="Amount" error={error} hint="Test money, moved in from outside PayLedger">
        <MoneyInput
          id="fund-amount"
          placeholder="0.00"
          value={amount}
          invalid={Boolean(error)}
          onChange={(e) => {
            setAmount(e.target.value)
            setError(undefined)
          }}
          onBlur={() => amount !== '' && !parsed.ok && setError(parsed.error)}
        />
      </Field>
      {failure && <ErrorNotice error={failure} />}
    </Sheet>
  )
}

export function AccountDetail() {
  const { id = '' } = useParams()
  const account = useAccount(id)
  const [funding, setFunding] = useState(false)
  const a = account.data
  const isUser = a?.kind === 'USER_AVAILABLE'
  const available = useLedger(a ? a.id : undefined)
  const held = useLedger(a?.heldAccountId)
  const entries: (LedgerEntry & { side: string })[] = [
    ...(available.data ?? []).map((e) => ({ ...e, side: isUser ? 'Available' : a ? kindLabel[a.kind] : '' })),
    ...(held.data ?? []).map((e) => ({ ...e, side: 'Held' })),
  ].sort((x, y) => y.createdAt - x.createdAt)

  if (account.error) {
    return (
      <div className="page">
        <Link to="/accounts" className="back">Accounts</Link>
        <ErrorNotice error={describeError(account.error)} action={<Button onClick={() => account.refetch()}>Try again</Button>} />
      </div>
    )
  }

  return (
    <div className="page">
      <Link to="/accounts" className="back">Accounts</Link>
      <PageHeader title={a ? accountName(a.ownerRef, a.kind) : 'Account'}>
        {isUser && <Button variant="primary" onClick={() => setFunding(true)}>Add funds</Button>}
      </PageHeader>
      <div className="account-head">
        {a ? <span className="meta">{kindLabel[a.kind]} account <IdText value={a.id} label="Copy account id" /></span> : <Skeleton width={260} />}
        <dl className="pairs pairs--inline pairs--large">
          {isUser ? (
            <>
              <div><dt>Available</dt><dd><Money paise={a!.available ?? 0} size="figure" /></dd></div>
              <div><dt>Held</dt><dd><Money paise={a!.held ?? 0} size="figure" /></dd></div>
            </>
          ) : (
            <div><dt>Balance</dt><dd>{a ? <Money paise={a.balanceMinor ?? 0} size="figure" /> : <Skeleton width={160} height={36} />}</dd></div>
          )}
        </dl>
      </div>
      <section className="panel" aria-labelledby="entries-title">
        <div className="panel__head">
          <h2 id="entries-title">Ledger entries</h2>
          <span className="meta">Newest first</span>
        </div>
        {available.isPending ? (
          <Skeleton width="100%" height={120} />
        ) : entries.length === 0 ? (
          <EmptyState
            text="Entries appear when money moves in or out of this account"
            action={isUser ? <Button variant="primary" onClick={() => setFunding(true)}>Add funds</Button> : <Link className="btn btn--primary" to="/payments?new=1">Create payment</Link>}
          />
        ) : (
          <table className="table table--stack">
            <thead>
              <tr>
                <th scope="col">Time</th>
                <th scope="col">Transaction</th>
                {isUser && <th scope="col">Balance</th>}
                <th scope="col" className="is-num">Dr (out)</th>
                <th scope="col" className="is-num">Cr (in)</th>
              </tr>
            </thead>
            <tbody>
              {entries.map((e) => (
                <tr key={e.id}>
                  <td data-label="Time" className="nowrap">{formatDate(e.createdAt)}</td>
                  <td data-label="Transaction"><IdText value={e.transactionId} label="Copy transaction id" /></td>
                  {isUser && <td data-label="Balance">{e.side}</td>}
                  <td data-label="Dr (out)" className="is-num">{e.direction === 'DEBIT' ? <Money paise={e.amountMinor} /> : ''}</td>
                  <td data-label="Cr (in)" className="is-num">{e.direction === 'CREDIT' ? <Money paise={e.amountMinor} /> : ''}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>
      <FundSheet account={funding ? a ?? null : null} onClose={() => setFunding(false)} />
    </div>
  )
}
