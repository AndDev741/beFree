import { useEffect, useState } from 'react';
import { Check, Copy, X } from '@phosphor-icons/react';
import { api, type Connection } from './api';

const day = (iso: string) =>
  new Date(iso).toLocaleDateString('pt-PT', { day: 'numeric', month: 'short' });

/**
 * The outside apps you let in through the MCP endpoint, and the address a new
 * one needs. Disconnecting one here ends its tokens on the spot.
 */
export function Connections() {
  const [list, setList] = useState<Connection[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [copied, setCopied] = useState(false);
  const address = `${window.location.origin}/mcp`;

  useEffect(() => {
    let live = true;
    api
      .connections()
      .then((c) => live && setList(c))
      .catch(() => live && setFailed(true));
    return () => {
      live = false;
    };
  }, []);

  async function copy() {
    try {
      await navigator.clipboard.writeText(address);
      setCopied(true);
      setTimeout(() => setCopied(false), 1600);
    } catch {
      // no clipboard here: the field is selectable, so it can be copied by hand
    }
  }

  async function disconnect(c: Connection) {
    if (!confirm(`Desligar ${c.app}? Deixa de ter acesso ao beFree.`)) return;
    try {
      await api.disconnect(c.id);
    } catch {
      // gone already or the call failed: the reload below shows which
    }
    setList(await api.connections().catch(() => list));
  }

  return (
    <div>
      {failed && <span className="err">Não deu para carregar as aplicações.</span>}

      {list?.map((c) => (
        <div key={c.id} className="arow approw">
          <div style={{ minWidth: 0 }}>
            <div className="appname">{c.app}</div>
            <div className="afig">
              {c.writeAccess ? 'lê e altera' : 'só lê'}
              {' · '}
              {c.lastUsedAt ? `usada a ${day(c.lastUsedAt)}` : `ligada a ${day(c.connectedAt)}`}
            </div>
          </div>
          <span className="grow" />
          <button className="iconbtn" onClick={() => void disconnect(c)} aria-label={`Desligar ${c.app}`}>
            <X size={15} />
          </button>
        </div>
      ))}

      {list?.length === 0 && <p className="help">Nenhuma aplicação ligada.</p>}

      <div className="field" style={{ marginTop: 12 }}>
        <label htmlFor="mcpurl">Endereço para ligar o Claude ou outro agente</label>
        <div className="pickrow">
          <input
            id="mcpurl"
            className="input mini"
            readOnly
            value={address}
            onFocus={(e) => e.target.select()}
          />
          <button className="iconbtn" onClick={() => void copy()} aria-label="Copiar o endereço">
            {copied ? <Check size={15} weight="bold" /> : <Copy size={15} />}
          </button>
        </div>
      </div>
    </div>
  );
}
