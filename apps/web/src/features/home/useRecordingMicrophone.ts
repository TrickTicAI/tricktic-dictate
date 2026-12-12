import { useEffect, useState } from 'react';
import { invoke, isTauri } from '../desktop-session/runtime/native';

/**
 * The name of the microphone a desktop recording was made with, as the
 * recorder saved it when capture started. Null in the browser, for older
 * recordings, or until asked for (`id` null).
 */
export function useRecordingMicrophone(id: string | null): string | null {
  const [name, setName] = useState<{ id: string; name: string | null } | null>(null);
  useEffect(() => {
    if (!id || !isTauri()) return;
    let live = true;
    invoke<string | null>('capture_microphone', { id })
      .then(value => { if (live) setName({ id, name: value ?? null }); })
      .catch(() => { if (live) setName({ id, name: null }); });
    return () => { live = false; };
  }, [id]);
  return name && name.id === id ? name.name : null;
}
