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

export const houseStair = {x:2.29, width:1.13, footZ:.56, tread:.27, rises:15};
houseStair.landingZ = houseStair.footZ - (houseStair.rises-1)*houseStair.tread;
export const stairwell = {left:1.49, right:3.10, front:.63, back:houseStair.landingZ};
export const libraryPorch = {x:6.78, width:2.58, doorZ:1.02, lipZ:2.10, tread:.37, rises:4};

// The fourth rise is the landing itself. Its back edge meets the sliding door.
export const gardenTreads = Array.from({length:libraryPorch.rises-1}, (_,i) => ({
  back: libraryPorch.lipZ+i*libraryPorch.tread,
  front: libraryPorch.lipZ+(i+1)*libraryPorch.tread,
  y: libraryY - (i+1)*(libraryY-pavingY)/libraryPorch.rises,
}));
export const stairFootZ = gardenTreads[gardenTreads.length-1].front;
export const bench = {x:6.05, z:8.03, edgeZ:8.35, railY:pavingY+.25};
