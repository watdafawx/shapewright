// Shapewright Drones GameTest script. Copied into run/kubejs by "gradlew runGameTestServer -PwithKubeJS";
// EventGameTests checks what it does. Only reacts to the test schematics' names, so it leaves real builds alone.

ShapewrightDroneEvents.buildStarted(event => {
  if (event.schematicName == 'kubejs_refuse.litematic') {
    event.setCancelMessage('Refused by the test script')
    event.cancel()
  }
})

ShapewrightDroneEvents.blockPlaced(event => {
  // The test builds a 2x2x2 cube 3 blocks above the station: veto its bottom layer.
  if (event.schematicName == 'kubejs_veto.litematic' && event.pos.y == event.stationPos.y + 3) {
    event.cancel()
  }
})

ShapewrightDroneEvents.blockCleared(event => {
  if (event.schematicName.startsWith('kubejs_')) console.info(`[AA test] clearing ${event.blockId} at ${event.pos}`)
})

ShapewrightDroneEvents.buildBlocked(event => {
  console.info(`[AA test] build blocked: ${event.reason} ${event.message}`)
})

ShapewrightDroneEvents.buildFinished(event => {
  if (!event.schematicName.startsWith('kubejs_')) return
  console.info(`[AA test] finished ${event.schematicName}: ${event.outcome}, ${event.blocksTotal} blocks, `
    + `skipped by events ${event.skippedByEvents}, still building ${ShapewrightDrones.isBuilding(event.station)}, `
    + `status ${ShapewrightDrones.getStatus(event.station)}`)
})

ServerEvents.recipes(event => {
  event.recipes.shapewright.guide_book().id('kubejs:aa_test_guide_book')
})