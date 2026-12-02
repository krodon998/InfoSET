// World metres. Use finished surfaces for thresholds, feet, sockets and snow.
export const caseHalf = 14.15;
export const siteHalf = 11.65;
export const pavingY = .16;
export const livingY = .60;
export const bedroomY = 3.32;
export const libraryY = .80;
export const bedroomRoofY = 5.74;
export const libraryRoofY = 3.28;
export const pool = {west:-6.56, east:3.02, back:1.78, front:15.78, water:.00, bed:-.94};
export const ladder = {z:9.50, width:.56, socketX:3.43, waterX:2.76};

// Keep the bedroom threshold fixed. Thirteen 24 cm goings and the upper
// landing give fourteen equal rises and a cross-passage at the pool window.
export const houseStair = {x:2.29, width:1.13, landingZ:-3.22, tread:.24, rises:14};
houseStair.footZ = houseStair.landingZ + (houseStair.rises-1)*houseStair.tread;
export const stairwell = {left:1.49, right:3.10, front:.63, back:houseStair.landingZ};
export const libraryPorch = {x:6.78, width:2.58, doorZ:1.02, lipZ:2.10, tread:.37, rises:4};

// The fourth rise is the landing itself. Its back edge meets the sliding door.
export const gardenTreads = Array.from({length:libraryPorch.rises-1}, (_,i) => ({
  back: libraryPorch.lipZ+i*libraryPorch.tread,
  front: libraryPorch.lipZ+(i+1)*libraryPorch.tread,
  y: libraryY - (i+1)*(libraryY-pavingY)/libraryPorch.rises,
}));
export const stairFootZ = gardenTreads[gardenTreads.length-1].front;
export const bench = {x:4.22, z:7.45};
export const pergolaCenter = {x:7.19,z:10.76};
const windX=pergolaCenter.x-bench.x,windZ=pergolaCenter.z-bench.z,run=Math.hypot(windX,windZ);
export const courtWind = {x:windX/run,z:windZ/run};
export const loungers = {x:6.30,z:[13.22,14.75]};
export const eastWalk = {x:10.63,width:1.62,back:-2.30,front:15.19,y:.20};
export const courtBridge = {left:9.235,right:9.83,z:8.15,width:1.30};

// The road only starts falling beyond the entire pedestrian crossing.
export const drive={bayEnd:10.40,crest:11.84,end:20.30,drop:1.03,y:.20,z:-5.21,width:2.84};
export const arrival={left:8.95,right:eastWalk.x+eastWalk.width/2,back:-3.59,front:eastWalk.back};
export const driveHeight=x=>drive.y-drive.drop*Math.max(0,x-drive.crest)/(drive.end-drive.crest);

export const shelteredDriveStart=drive.bayEnd-.68;
export function driveExposure(x,z) {
  const u=Math.min(1,Math.max(0,Math.max((x-shelteredDriveStart)/.93,(z+4.30)/.61)));
  return u*u*(3-2*u);
}

// Snow thins along the L-shaped walk from the passenger side to the garden.
export function arrivalSnow(x,z) {
  const stem=Math.hypot(x-eastWalk.x,Math.min(0,z+3.98));
  const turn=Math.hypot(Math.max(0,x-eastWalk.x),z+3.98);
  const u=Math.min(1,Math.max(0,(Math.min(stem,turn)-.28)/.53));
  return .012+.095*u*u*(3-2*u);
}
