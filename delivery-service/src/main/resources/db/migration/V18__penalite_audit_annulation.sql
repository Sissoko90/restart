-- Traçabilité de l'annulation d'une pénalité (non-répudiation d'un acte
-- financier) : qui a annulé, et quand. Symétrique de emise_par. Nullables :
-- une pénalité EMISE n'est pas encore annulée.
ALTER TABLE penalite ADD COLUMN annulee_par VARCHAR(255);
ALTER TABLE penalite ADD COLUMN annulee_le TIMESTAMP;
