import { getJSON } from "./api";
import type { IntensityDistribution } from "./intensity";

export const fetchIntensityDistribution = (weeks = 12) =>
  getJSON<IntensityDistribution>(`/api/metrics/intensity-distribution?weeks=${weeks}`);
