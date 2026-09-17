/**
 * Returns whether an async response still belongs to the active view request.
 */
export function isCurrentRequest(generation: number, activeGeneration: number): boolean {
  return generation === activeGeneration
}
