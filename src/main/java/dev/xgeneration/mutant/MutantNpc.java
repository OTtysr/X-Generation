package dev.xgeneration.mutant;

import dev.xgeneration.genetics.GeneSurvey;

/** Implemented by mutant NPCs that can yield a gene sample when interacted with via the Sample Extractor. */
public interface MutantNpc {
    GeneSurvey.Lineage geneLineage();
}
