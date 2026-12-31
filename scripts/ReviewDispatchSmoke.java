import me.rerere.rikkahub.data.repository.ReviewDispatch;
import static me.rerere.rikkahub.data.repository.ReviewDispatch.Operation.*;

class ReviewDispatchSmoke {
    static void check(boolean x) { if (!x) throw new AssertionError(); }
    public static void main(String[] a) {
        String id="resp_known";
        check(ReviewDispatch.decide("READY",null,false,true,true)==CREATE);
        check(ReviewDispatch.claimable("READY",null,false));
        check(!ReviewDispatch.claimable("SENDING",null,false));
        check(ReviewDispatch.decide("SENDING",null,false,true,true)==UNKNOWN);
        check(ReviewDispatch.decide("SENDING",null,true,false,false)==UNKNOWN);
        check(ReviewDispatch.decide("WAITING",id,false,true,true)==POLL);
        check(ReviewDispatch.decide("WAITING",id,true,true,true)==CANCEL);
        check(ReviewDispatch.decide("WAITING",id,false,false,true)==CANCEL);
        check(ReviewDispatch.decide("WAITING",id,true,true,false)==PAUSE);
        check(ReviewDispatch.decide("READY",null,false,false,true)==LOCAL_CANCEL);
        check(ReviewDispatch.decide("WAITING","../resp",false,true,true)==UNKNOWN);
        check(ReviewDispatch.decide("DONE",id,false,true,true)==NONE);
        check(ReviewDispatch.decide("EXPIRED",id,false,true,true)==NONE);
        check(ReviewDispatch.withinBudget(0.014,0.05));
        check(!ReviewDispatch.withinBudget(0.06,0.05));
        check(!ReviewDispatch.withinBudget(Double.NaN,0.05));
        check(!ReviewDispatch.withinBudget(1,Double.POSITIVE_INFINITY));
        System.out.println("17 offline assertions passed (production dispatch/claim/budget)");
    }
}
