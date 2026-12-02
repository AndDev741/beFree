import { useEffect, useState } from 'react';
import { WarningCircle } from '@phosphor-icons/react';
import { api, ApiError, type Consent as Asking } from './api';

/** Why the server turned a request down, by the code OAuth gives each reason. */
const REASONS: Record<string, string> = {
  invalid_client: 'A aplicação que fez o pedido não está registada neste beFree.',
  invalid_redirect_uri: 'O endereço para onde a resposta iria não é o que a aplicação registou.',
  invalid_request: 'O pedido chegou incompleto.',
};

/** A refused request comes back in OAuth's own JSON, with a code and a sentence for developers. */
function reason(e: unknown): string {
  if (!(e instanceof ApiError)) return 'Sem ligação ao servidor.';
  try {
    const body = JSON.parse(e.message) as { error?: string; error_description?: string };
    return REASONS[body.error ?? ''] ?? body.error_description ?? e.message;
  } catch {
    return e.message;
  }
}

/**
 * Where an outside app sends you to ask for access to the ledger. The shell
 * only renders it once you are signed in. The app's request stays in the
 * address bar and is passed on as it arrived, so the server judges what the
 * app sent and not something this screen rebuilt.
 */
export function Consent() {
  const search = window.location.search;
  const [asking, setAsking] = useState<Asking | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [write, setWrite] = useState(true);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let live = true;
    api
      .consent(search)
      .then((a) => live && setAsking(a))
      .catch((e) => live && setError(reason(e)));
    return () => {
      live = false;
    };
  }, [search]);

  async function answer(approve: boolean) {
    setBusy(true);
    try {
      const { redirect } = await api.decide(search, approve, write);
      // Stays busy: the browser is on its way back to the app
      window.location.assign(redirect);
    } catch (e) {
      setError(reason(e));
      setBusy(false);
    }
  }

  return (
    <div className="loginwrap">
      <div className="loginbox consent">
        <div className="logo" style={{ fontSize: 22, marginBottom: 4 }}>
          <img src="/logo.svg" alt="" width={28} height={28} />
          beFree
        </div>

        {error && (
          <div className="banner">
            <WarningCircle size={18} weight="fill" style={{ color: 'var(--crit)', flex: 'none', marginTop: 1 }} />
            <div>
              <b>Este pedido de ligação não pode avançar.</b>
              <p>{error}</p>
              <p>Volta à aplicação e tenta ligar de novo.</p>
            </div>
          </div>
        )}

        {!error && !asking && <div className="skel" style={{ height: 190 }} />}

        {!error && asking && (
          <>
            <div>
              <h1 className="asktitle">{asking.app} quer ligar-se ao teu beFree</h1>
              <p className="help" style={{ marginTop: 6 }}>
                {asking.local
                  ? `A resposta vai para um programa neste computador (${asking.redirectHost}).`
                  : `Depois de responderes, o browser volta para ${asking.redirectHost}.`}
              </p>
            </div>

            <div className="field">
              <label id="scope">O que pode fazer</label>
              <div className="seg" role="group" aria-labelledby="scope">
                <button type="button" aria-pressed={write} onClick={() => setWrite(true)}>
                  Ler e alterar
                </button>
                <button type="button" aria-pressed={!write} onClick={() => setWrite(false)}>
                  Só ler
                </button>
              </div>
              <span className="help">
                {write
                  ? 'Vê movimentos, orçamentos, objetivos e empréstimos, e pode registar, editar e apagar por ti.'
                  : 'Vê movimentos, orçamentos, objetivos e empréstimos. Não muda nada.'}
              </span>
            </div>

            <div className="formrow">
              <button className="btn" disabled={busy} onClick={() => void answer(true)}>
                {busy ? 'A ligar…' : 'Autorizar'}
              </button>
              <button className="btn ghost" disabled={busy} onClick={() => void answer(false)}>
                Recusar
              </button>
            </div>

            <p className="help">Podes desligar a aplicação quando quiseres, nas definições.</p>
          </>
        )}
      </div>
    </div>
  );
}
