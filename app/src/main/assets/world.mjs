import { residences, gardens } from './homes.mjs'
import { makeKit } from './mesh.mjs'
import { buildings } from './buildings.mjs'
import { roadwork } from './streets.mjs'
import { landscape } from './landscape.mjs'

export function createWorld(ao) {
  const kit = makeKit(ao)
  landscape(kit)
  roadwork(kit)
  buildings(kit)
  residences(kit)
  gardens(kit)
  return { geo: kit.g, walk: kit.walk }
}
