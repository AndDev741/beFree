/**
 * Holds the types in api.ts to the backend's spec. schema.d.ts is generated from
 * ../backend/openapi.json (npm run contract); nothing here exists at run time.
 *
 * api.ts keeps its own types because they say what the spec cannot: which fields are null, and
 * when. What tsc checks here is that every field the app reads is one the backend sends, with the
 * same kind of value, all the way down. A failure names the field: Type '".repayments[].note"'
 * does not satisfy the constraint 'never'.
 */
import type * as App from './api';
import type { components } from './schema';

type Wire = components['schemas'];

/** The path of every field of C that W lacks or has with another kind of value; never when all fit. */
type Mismatch<C, W, P extends string = ''> =
  [NonNullable<W>] extends [NonNullable<C>] ? never
  // A plain value may be narrower here than in the spec: a union of literals where it says string
  : [NonNullable<C>] extends [string | number | boolean] ? ([NonNullable<C>] extends [NonNullable<W>] ? never : P)
  : [NonNullable<C>] extends [readonly (infer CI)[]]
    ? ([NonNullable<W>] extends [readonly (infer WI)[]] ? Mismatch<CI, WI, `${P}[]`> : P)
  : [NonNullable<C>] extends [object]
    ? {
        [K in keyof NonNullable<C> & string]-?: K extends keyof NonNullable<W>
          ? Mismatch<NonNullable<C>[K], NonNullable<W>[K], `${P}.${K}`>
          : `${P}.${K}`;
      }[keyof NonNullable<C> & string]
  : P;

type Fits<M extends never> = M;
type Body<F extends (...args: never[]) => unknown, I extends number> = Parameters<F>[I];
type Api = typeof App.api;

export type ContractChecks = [
  // What the backend answers
  Fits<Mismatch<App.Session, Wire['Session']>>,
  Fits<Mismatch<App.Settings, Wire['Settings']>>,
  Fits<Mismatch<App.Transaction, Wire['TransactionResponse']>>,
  Fits<Mismatch<App.Category, Wire['Category']>>,
  Fits<Mismatch<App.BudgetView, Wire['BudgetView']>>,
  Fits<Mismatch<App.GoalView, Wire['GoalView']>>,
  Fits<Mismatch<App.LoanView, Wire['LoanView']>>,
  Fits<Mismatch<App.Repayment, Wire['RepaymentView']>>,
  Fits<Mismatch<App.Summary, Wire['Summary']>>,
  Fits<Mismatch<App.Consent, Wire['Consent']>>,
  Fits<Mismatch<App.Connection, Wire['Connection']>>,
  // What the app sends
  Fits<Mismatch<Body<Api['createTransaction'], 0>, Wire['TransactionRequest']>>,
  Fits<Mismatch<Body<Api['updateTransaction'], 1>, Wire['TransactionRequest']>>,
  Fits<Mismatch<Body<Api['createGoal'], 0>, Wire['GoalRequest']>>,
  Fits<Mismatch<Body<Api['updateGoal'], 1>, Wire['GoalRequest']>>,
  Fits<Mismatch<Body<Api['contribute'], 1>, Wire['ContributionRequest']>>,
  Fits<Mismatch<Body<Api['createLoan'], 0>, Wire['LoanRequest']>>,
  Fits<Mismatch<Body<Api['updateLoan'], 1>, Wire['LoanRequest']>>,
  Fits<Mismatch<Body<Api['repayLoan'], 1>, Wire['RepaymentRequest']>>,
];
