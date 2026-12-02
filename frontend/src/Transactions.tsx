import { useEffect, useMemo, useState, type CSSProperties, type FormEvent } from 'react';
import {
  CaretDown, CaretUp, CaretUpDown, Check, FunnelSimpleX, PencilSimple, PiggyBank, Plus, Receipt, Trash, X,
} from '@phosphor-icons/react';
import { api, currentMonth, eur, monthLabel, type Transaction, type TransactionType } from './api';
import { useLoad } from './hooks';
import { Card, CategoryField, Empty, ErrorBanner, Skeleton } from './ui';

interface Props {
  month: string;
  revision: number;
  onChanged: () => void;
  startDay: number;
}

/** A row being edited. Amounts stay strings while typing, so "12," is not NaN. */
interface Draft {
  id: number;
  type: TransactionType;
  amount: string;
  description: string;
  occurredOn: string;
  categoryId: number | null;
  goalId: number | null;
}

/** Today when you are looking at the month you are living in, else where that month starts. */
function defaultDate(month: string, startDay: number) {
  const today = new Date();
  if (month === currentMonth(startDay, today)) {
    return today.toISOString().slice(0, 10);
  }
  const [y, m] = month.split('-').map(Number);
  const first = startDay > 1 ? new Date(y, m - 2, startDay) : new Date(y, m - 1, 1);
  return `${first.getFullYear()}-${String(first.getMonth() + 1).padStart(2, '0')}-${String(first.getDate()).padStart(2, '0')}`;
}

const dayLabel = (iso: string) =>
  new Date(iso + 'T00:00:00').toLocaleDateString('pt-PT', { day: '2-digit', month: 'short' });

type SortKey = 'date' | 'description' | 'category' | 'amount';
type SortDir = 'asc' | 'desc';
interface Sort { key: SortKey; dir: SortDir }

/** Newest on top, so what you just registered is the first thing you see. */
const DEFAULT_SORT: Sort = { key: 'date', dir: 'desc' };

/** The way a column sorts on its first click: dates and amounts biggest first, words from A. */
const FIRST_DIR: Record<SortKey, SortDir> = { date: 'desc', amount: 'desc', description: 'asc', category: 'asc' };

const NO_CATEGORY = '__none__';

interface Filters {
  text: string;
  /** A category name, NO_CATEGORY, or empty for all of them. */
  category: string;
  type: TransactionType | '';
}

const NO_FILTERS: Filters = { text: '', category: '', type: '' };

const collator = new Intl.Collator('pt-PT', { sensitivity: 'base', numeric: true });

/** Lower case without accents, so "cafe" finds "Café". */
const fold = (s: string) => s.normalize('NFD').replace(/\p{Diacritic}/gu, '').toLowerCase();

function sortRows(rows: Transaction[], { key, dir }: Sort): Transaction[] {
  const sign = dir === 'asc' ? 1 : -1;
  return [...rows].sort((a, b) => {
    if (key === 'date') {
      return (a.occurredOn.localeCompare(b.occurredOn) || a.id - b.id) * sign;
    }
    if (key === 'amount') {
      const byAmount = (a.amount - b.amount) * sign;
      if (byAmount) return byAmount;
    } else {
      const x = key === 'description' ? a.description : a.category;
      const y = key === 'description' ? b.description : b.category;
      // Rows with nothing to compare stay at the bottom whichever way you sort
      if (!x !== !y) return x ? -1 : 1;
      const byText = x && y ? collator.compare(x, y) * sign : 0;
      if (byText) return byText;
    }
    // Ties show the newest entry first
    return b.occurredOn.localeCompare(a.occurredOn) || b.id - a.id;
  });
}

function matches(t: Transaction, f: Filters): boolean {
  if (f.type && t.type !== f.type) return false;
  if (f.category === NO_CATEGORY ? t.category !== null : f.category && t.category !== f.category) return false;
  const needle = fold(f.text.trim());
  if (!needle) return true;
  return [t.description, t.category, t.goal].some((s) => s && fold(s).includes(needle));
}

function SortHeader({ label, column, sort, onSort, style, right }: {
  label: string;
  column: SortKey;
  sort: Sort;
  onSort: (column: SortKey) => void;
  style?: CSSProperties;
  right?: boolean;
}) {
  const active = sort.key === column;
  const Icon = !active ? CaretUpDown : sort.dir === 'asc' ? CaretUp : CaretDown;
  return (
    <th
      style={{ ...style, textAlign: right ? 'right' : undefined }}
      aria-sort={active ? (sort.dir === 'asc' ? 'ascending' : 'descending') : 'none'}
    >
      <button type="button" className={active ? 'sorth on' : 'sorth'} onClick={() => onSort(column)}>
        {label}
        <Icon size={11} weight="bold" />
      </button>
    </th>
  );
}

export function Transactions({ month, revision, onChanged, startDay }: Props) {
  const list = useLoad(() => api.transactions(month), `tx:${month}:${revision}`);
  const categories = useLoad(() => api.categories(), `cat:${revision}`);
  const goals = useLoad(() => api.goals(), `goals:${revision}`);

  const [type, setType] = useState<TransactionType>('EXPENSE');
  const [amount, setAmount] = useState('');
  const [description, setDescription] = useState('');
  const [occurredOn, setOccurredOn] = useState(() => defaultDate(month, startDay));
  const [categoryId, setCategoryId] = useState<number | null>(null);
  const [goalId, setGoalId] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);
  const [editing, setEditing] = useState<Draft | null>(null);
  const [sort, setSort] = useState<Sort>(DEFAULT_SORT);
  const [filters, setFilters] = useState<Filters>(NO_FILTERS);

  // Changing month up in the header should move the default date with it
  useEffect(() => setOccurredOn(defaultDate(month, startDay)), [month, startDay]);

  async function add(e: FormEvent) {
    e.preventDefault();
    const value = Number(amount.replace(',', '.'));
    if (!Number.isFinite(value) || value <= 0) {
      setFormError('O valor tem de ser maior que zero.');
      return;
    }
    setBusy(true);
    setFormError(null);
    try {
      await api.createTransaction({
        amount: value,
        type,
        description: description.trim() || null,
        occurredOn,
        categoryId,
        goalId: type === 'EXPENSE' ? goalId : null,
      });
      setAmount('');
      setDescription('');
      onChanged();
    } catch (err) {
      setFormError(err instanceof Error ? err.message : 'Não consegui gravar.');
    } finally {
      setBusy(false);
    }
  }

  async function remove(t: Transaction) {
    if (!confirm(`Apagar ${eur(t.amount)} € ${t.description ?? ''}?`)) return;
    await api.deleteTransaction(t.id);
    onChanged();
  }

  async function saveEdit(draft: Draft) {
    const value = Number(draft.amount.replace(',', '.'));
    if (!Number.isFinite(value) || value <= 0) return;
    await api.updateTransaction(draft.id, {
      amount: value,
      type: draft.type,
      description: draft.description,
      occurredOn: draft.occurredOn,
      ...(draft.categoryId === null ? { clearCategory: true } : { categoryId: draft.categoryId }),
      ...(draft.goalId === null || draft.type === 'INCOME' ? { clearGoal: true } : { goalId: draft.goalId }),
    });
    setEditing(null);
    onChanged();
  }

  const rows = list.data ?? [];
  const cats = categories.data ?? [];
  // Only a jar with something in it can pay for anything
  const jars = (goals.data ?? []).filter((g) => g.saved > 0);

  const visible = useMemo(
    () => sortRows(rows.filter((t) => matches(t, filters)), sort),
    [rows, filters, sort],
  );
  // The category filter only offers what this month has, so no choice comes back empty
  const monthCats = useMemo(
    () => [...new Set(rows.flatMap((t) => (t.category ? [t.category] : [])))].sort(collator.compare),
    [rows],
  );
  const filtering = filters.text.trim() !== '' || filters.category !== '' || filters.type !== '';

  function sortBy(column: SortKey) {
    setSort((s) => (s.key === column
      ? { key: column, dir: s.dir === 'asc' ? 'desc' : 'asc' }
      : { key: column, dir: FIRST_DIR[column] }));
  }

  return (
    <>
      <Card title="Novo movimento" hint={monthLabel(month)}>
        <form className="formrow" onSubmit={add}>
          <div className="seg" role="group" aria-label="Tipo">
            <button type="button" onClick={() => setType('EXPENSE')} aria-pressed={type === 'EXPENSE'}>
              Gasto
            </button>
            <button type="button" onClick={() => setType('INCOME')} aria-pressed={type === 'INCOME'}>
              Entrada
            </button>
          </div>
          <div className="field" style={{ width: 118 }}>
            <label htmlFor="a">Valor (€)</label>
            <input id="a" className="input num" inputMode="decimal" placeholder="12,50"
                   value={amount} onChange={(e) => setAmount(e.target.value)} />
          </div>
          <div className="field" style={{ flex: 1, minWidth: 160 }}>
            <label htmlFor="d">Descrição</label>
            <input id="d" className="input" placeholder="almoço"
                   value={description} onChange={(e) => setDescription(e.target.value)} />
          </div>
          <div className="field" style={{ width: 168 }}>
            <label htmlFor="c">Categoria</label>
            <CategoryField id="c" categories={cats} value={categoryId}
                           onChange={setCategoryId} onCreated={onChanged} />
          </div>
          {type === 'EXPENSE' && jars.length > 0 && (
            <div className="field" style={{ width: 170 }}>
              <label htmlFor="g">Sai de</label>
              <select id="g" className="input" value={goalId ?? ''}
                      onChange={(e) => setGoalId(e.target.value ? Number(e.target.value) : null)}>
                <option value="">Do dinheiro do mês</option>
                {jars.map((g) => (
                  <option key={g.id} value={g.id}>{g.name} ({eur(g.saved)} €)</option>
                ))}
              </select>
            </div>
          )}
          <div className="field" style={{ width: 150 }}>
            <label htmlFor="o">Data</label>
            <input id="o" className="input" type="date" value={occurredOn}
                   onChange={(e) => setOccurredOn(e.target.value)} />
          </div>
          <button className="btn" type="submit" disabled={busy || !amount}>
            <Plus size={15} weight="bold" />
            Registar
          </button>
        </form>
        {formError && <p className="err" style={{ marginTop: 10 }}>{formError}</p>}
      </Card>

      <Card
        title="Movimentos"
        hint={!rows.length ? undefined
          : filtering ? `${visible.length} de ${rows.length} em ${monthLabel(month)}`
          : `${rows.length} em ${monthLabel(month)}`}
      >
        {list.error ? (
          <ErrorBanner message={list.error} onRetry={list.reload} />
        ) : list.loading ? (
          <Skeleton rows={6} />
        ) : rows.length === 0 ? (
          <Empty
            icon={<Receipt size={30} />}
            title="Nada neste mês"
            body="Regista acima, ou manda uma mensagem ao assistente e ele trata disso."
          />
        ) : (
          <table>
            <thead>
              <tr>
                <SortHeader label="Data" column="date" sort={sort} onSort={sortBy} style={{ width: 78 }} />
                <SortHeader label="Descrição" column="description" sort={sort} onSort={sortBy} />
                <SortHeader label="Categoria" column="category" sort={sort} onSort={sortBy} style={{ width: 130 }} />
                <SortHeader label="Valor" column="amount" sort={sort} onSort={sortBy} style={{ width: 110 }} right />
                <th style={{ width: 66 }} />
              </tr>
              <tr className="filters">
                <th />
                <th>
                  <input
                    className="input mini"
                    type="search"
                    placeholder="procurar"
                    aria-label="Procurar nos movimentos"
                    value={filters.text}
                    onChange={(e) => setFilters({ ...filters, text: e.target.value })}
                  />
                </th>
                <th>
                  <select
                    className="input mini"
                    aria-label="Filtrar por categoria"
                    value={filters.category}
                    onChange={(e) => setFilters({ ...filters, category: e.target.value })}
                  >
                    <option value="">Todas</option>
                    {monthCats.map((c) => <option key={c} value={c}>{c}</option>)}
                    {/* Moving to a month without it should not hide which category is filtering */}
                    {filters.category && filters.category !== NO_CATEGORY && !monthCats.includes(filters.category) && (
                      <option value={filters.category}>{filters.category}</option>
                    )}
                    <option value={NO_CATEGORY}>Sem categoria</option>
                  </select>
                </th>
                <th>
                  <select
                    className="input mini"
                    aria-label="Filtrar por tipo"
                    value={filters.type}
                    onChange={(e) => setFilters({ ...filters, type: e.target.value as Filters['type'] })}
                  >
                    <option value="">Tudo</option>
                    <option value="EXPENSE">Gastos</option>
                    <option value="INCOME">Entradas</option>
                  </select>
                </th>
                <th>
                  {filtering && (
                    <div className="rowbtns">
                      <button className="iconbtn" onClick={() => setFilters(NO_FILTERS)} aria-label="Limpar filtros" title="Limpar filtros">
                        <FunnelSimpleX size={15} />
                      </button>
                    </div>
                  )}
                </th>
              </tr>
            </thead>
            <tbody>
              {visible.length === 0 && (
                <tr>
                  <td colSpan={5} className="nomatch">
                    Nenhum movimento com estes filtros.{' '}
                    <button type="button" className="linkbtn" onClick={() => setFilters(NO_FILTERS)}>Limpar filtros</button>
                  </td>
                </tr>
              )}
              {visible.map((t) =>
                editing?.id === t.id ? (
                  <tr key={t.id}>
                    <td>
                      <input className="input mini" type="date" value={editing.occurredOn}
                             onChange={(e) => setEditing({ ...editing, occurredOn: e.target.value })} />
                      <button
                        type="button"
                        className="dirbtn"
                        onClick={() => setEditing({
                          ...editing,
                          type: editing.type === 'EXPENSE' ? 'INCOME' : 'EXPENSE',
                          goalId: editing.type === 'EXPENSE' ? null : editing.goalId,
                        })}
                        title="Trocar entre gasto e entrada"
                      >
                        {editing.type === 'INCOME' ? '＋ entrada' : '− gasto'}
                      </button>
                    </td>
                    <td>
                      <input className="input mini" value={editing.description}
                             onChange={(e) => setEditing({ ...editing, description: e.target.value })} />
                    </td>
                    <td>
                      <CategoryField
                        compact
                        categories={cats}
                        value={editing.categoryId}
                        onChange={(id) => setEditing({ ...editing, categoryId: id })}
                        onCreated={() => categories.reload()}
                      />
                      {editing.type === 'EXPENSE' && (jars.length > 0 || t.goalId !== null || editing.goalId !== null) && (
                        <select
                          className="input mini"
                          style={{ marginTop: 4 }}
                          aria-label="Sai de"
                          value={editing.goalId ?? ''}
                          onChange={(e) => setEditing({ ...editing, goalId: e.target.value ? Number(e.target.value) : null })}
                        >
                          <option value="">Do mês</option>
                          {(goals.data ?? []).map((g) => (
                            <option key={g.id} value={g.id}>{g.name}</option>
                          ))}
                          {/* A row an archived jar already paid for keeps showing it */}
                          {t.goalId !== null && goals.data && !goals.data.some((g) => g.id === t.goalId) && (
                            <option value={t.goalId}>{t.goal} (arquivado)</option>
                          )}
                        </select>
                      )}
                    </td>
                    <td>
                      <input
                        className="input mini num"
                        style={{ textAlign: 'right', color: editing.type === 'INCOME' ? 'var(--good)' : undefined }}
                        inputMode="decimal"
                        value={editing.amount}
                        onChange={(e) => setEditing({ ...editing, amount: e.target.value })}
                      />
                    </td>
                    <td>
                      <div className="rowbtns">
                        <button className="iconbtn" onClick={() => saveEdit(editing)} aria-label="Guardar">
                          <Check size={15} weight="bold" />
                        </button>
                        <button className="iconbtn" onClick={() => setEditing(null)} aria-label="Cancelar">
                          <X size={15} />
                        </button>
                      </div>
                    </td>
                  </tr>
                ) : (
                  <tr key={t.id}>
                    <td className="num" style={{ color: 'var(--ink-2)' }}>{dayLabel(t.occurredOn)}</td>
                    <td>
                      {t.description || <span style={{ color: 'var(--ink-3)' }}>sem descrição</span>}
                      {t.source === 'WHATSAPP' && <span className="tag" style={{ marginLeft: 8 }}>whatsapp</span>}
                      {t.source === 'MCP' && (
                        <span className="tag" style={{ marginLeft: 8 }} title="Registado por uma aplicação ligada">
                          mcp
                        </span>
                      )}
                    </td>
                    <td>
                      {t.category ? <span className="tag">{t.category}</span> : null}
                      {t.goal && (
                        <span className="tag jar" title={`Pago com o que juntaste em ${t.goal}`}>
                          <PiggyBank size={12} weight="fill" />
                          {t.goal}
                        </span>
                      )}
                    </td>
                    <td className="r num" style={t.type === 'INCOME' ? { color: 'var(--good)' } : undefined}>
                      {t.type === 'INCOME' ? '+' : '−'}{eur(t.amount)} €
                    </td>
                    <td>
                      <div className="rowbtns">
                        <button
                          className="iconbtn"
                          onClick={() => setEditing({
                            id: t.id,
                            type: t.type,
                            amount: String(t.amount),
                            description: t.description ?? '',
                            occurredOn: t.occurredOn,
                            categoryId: cats.find((c) => c.name === t.category)?.id ?? null,
                            goalId: t.goalId,
                          })}
                          aria-label="Editar"
                        >
                          <PencilSimple size={15} />
                        </button>
                        <button className="iconbtn" onClick={() => remove(t)} aria-label="Apagar">
                          <Trash size={15} />
                        </button>
                      </div>
                    </td>
                  </tr>
                ),
              )}
            </tbody>
          </table>
        )}
      </Card>
    </>
  );
}
