-- Conta bloqueada por um administrador: não entra, e as sessões abertas deixam de valer.
ALTER TABLE player ADD COLUMN blocked BOOLEAN DEFAULT FALSE NOT NULL;
